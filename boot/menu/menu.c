// SPDX-License-Identifier: GPL-2.0
/*
 * MAKELI boot menu. The kernel runs it once, before it mounts Android
 * (boot/menu/kernel.patch). Exit = start Android. It draws on /dev/fb0 and
 * reads the volume and power keys and the touch screen.
 *
 * "menu test" draws and reads input but never restarts the phone.
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/fb.h>
#include <linux/input.h>
#include <linux/reboot.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/sysmacros.h>
#include <time.h>
#include <unistd.h>
#include "font.h"	/* fontdata_8x16 from the kernel's lib/fonts */

#define DIR_ "/makeli"
#define WAIT_FIRST 5	/* seconds before Android starts by itself */
#define WAIT_IDLE 60	/* the same after a key was pressed */
#define HARD_LIMIT 600	/* never keep the phone from starting */

enum { ANDROID, RECOVERY, FASTBOOT, POWEROFF, COUNT };
static const char *const names[COUNT] = { "MAKELI OS", "RECOVERY", "FASTBOOT", "POWER OFF" };
static const char *const notes[COUNT] = { "Start Android", "TWRP", "Connect to a PC", "" };

#define RED 0xff3b4e
#define GREEN 0x00e676
#define BLUE 0x40a0ff
#define TEXT 0xe8ecf4
#define DIM 0x8a93a6
#define PANEL 0x0b0e14
static const uint32_t accents[COUNT] = { GREEN, BLUE, BLUE, RED };

static struct fb_var_screeninfo vi;
static struct fb_fix_screeninfo fi;
static uint8_t *fbmem;
static uint32_t *canvas;
static int fbfd = -1, W, H, page, test;

static void say(const char *s, int v)
{
	int fd = open(DIR_ "/kmsg", O_WRONLY);
	char b[128];
	int n = snprintf(b, sizeof(b), "makeli-menu: %s %d\n", s, v);

	if (fd >= 0) { if (write(fd, b, n) < 0) {} close(fd); }
	if (test) fputs(b, stderr);
}

static uint32_t pixel(uint32_t c)
{
	uint32_t p = ((c >> 16 & 255) >> (8 - vi.red.length)) << vi.red.offset |
		     ((c >> 8 & 255) >> (8 - vi.green.length)) << vi.green.offset |
		     ((c & 255) >> (8 - vi.blue.length)) << vi.blue.offset;
	return vi.transp.length ? p | 0xffu << vi.transp.offset : p;
}

static void rect(int x, int y, int w, int h, uint32_t c)
{
	uint32_t p = pixel(c);

	for (int j = y < 0 ? 0 : y; j < y + h && j < H; j++)
		for (int i = x < 0 ? 0 : x; i < x + w && i < W; i++)
			canvas[j * W + i] = p;
}

static void text(int x, int y, int s, uint32_t c, const char *t)
{
	for (; *t; t++, x += 8 * s)
		for (int r = 0; r < 16; r++)
			for (int b = 0; b < 8; b++)
				if (fontdata_8x16[(uint8_t)*t * 16 + r] & 0x80 >> b)
					rect(x + b * s, y + r * s, s, s, c);
}

static int row_y(int i) { return H * 34 / 100 + i * (H * 12 / 100); }
static int row_h(void) { return H * 10 / 100; }

static void draw(int sel, int left, const char *status)
{
	int m = W / 12, s = W / 180;	/* 4 on a 720 pixel wide screen */
	char b[64];

	if (s < 1) s = 1;
	rect(0, 0, W, H, 0);
	rect(0, 0, W / 3, 6, RED);
	rect(W / 3, 0, W / 3, 6, GREEN);
	rect(W / 3 * 2, 0, W - W / 3 * 2, 6, BLUE);
	text(m, H * 12 / 100, s * 2, RED, "MAKELI");
	text(m, H * 21 / 100, s - 1 ? s - 1 : 1, DIM, "BOOT MENU");
	for (int i = 0; i < COUNT; i++) {
		int y = row_y(i), h = row_h(), on = i == sel;

		rect(m, y, W - 2 * m, h, on ? accents[i] : 0x262c38);
		rect(m + 3, y + 3, W - 2 * m - 6, h - 6, on ? accents[i] : PANEL);
		text(m + 28, y + h / 2 - (notes[i][0] ? 15 : 8) * s, s, on ? 0 : TEXT, names[i]);
		if (notes[i][0])
			text(m + 28, y + h / 2 + 4 * s, s / 2 ? s / 2 : 1, on ? 0 : DIM, notes[i]);
	}
	if (status) snprintf(b, sizeof(b), "%s", status);
	else if (left >= 0) snprintf(b, sizeof(b), "Starting MAKELI OS in %d", left);
	else snprintf(b, sizeof(b), "Volume: move   Power: select");
	text(m, H * 86 / 100, s / 2 ? s / 2 : 1, TEXT, b);
	text(m, H * 89 / 100, s / 2 ? s / 2 : 1, DIM, status ? "" : left >= 0 ? "Press a volume key to stay here" : "You can also tap an entry");

	/* show it: copy to the hidden page, then switch to that page */
	page = (int)vi.yres_virtual >= 2 * H ? !page : 0;
	for (int y = 0; y < H; y++)
		memcpy(fbmem + (size_t)(page * H + y) * fi.line_length, canvas + y * W, W * 4);
	vi.xoffset = 0;
	vi.yoffset = page * H;
	vi.activate = FB_ACTIVATE_VBL;
	if (ioctl(fbfd, FBIOPAN_DISPLAY, &vi)) say("pan failed", errno);
}

/* There is no devtmpfs this early: make the nodes from sysfs. */
static int node(const char *sysdev, const char *name, int type)
{
	char p[300], b[32] = "";
	unsigned int ma, mi;
	int fd = open(sysdev, O_RDONLY);

	if (fd < 0) return -1;
	if (read(fd, b, sizeof(b) - 1) < 0) b[0] = 0;
	close(fd);
	if (sscanf(b, "%u:%u", &ma, &mi) != 2) return -1;
	snprintf(p, sizeof(p), DIR_ "/%s", name);
	unlink(p);
	if (mknod(p, type | 0600, makedev(ma, mi))) return -1;
	return open(p, (type == S_IFBLK ? O_WRONLY | O_SYNC : O_RDWR) | O_CLOEXEC | O_NONBLOCK);
}

/* Ask the bootloader for recovery, the way Android does it. */
static int request_recovery(void)
{
	char p[300], b[512], m[32] = "boot-recovery";
	struct dirent *e;
	DIR *d = opendir(DIR_ "/sys/class/block");
	int ok = -1;

	while (d && (e = readdir(d))) {
		snprintf(p, sizeof(p), DIR_ "/sys/class/block/%s/uevent", e->d_name);
		int fd = open(p, O_RDONLY), n;

		if (fd < 0) continue;
		n = read(fd, b, sizeof(b) - 1);
		close(fd);
		b[n > 0 ? n : 0] = 0;
		if (!strstr(b, "\nPARTNAME=para\n") && !strstr(b, "\nPARTNAME=misc\n")) continue;
		snprintf(p, sizeof(p), DIR_ "/sys/class/block/%s/dev", e->d_name);
		fd = node(p, "misc", S_IFBLK);
		if (fd >= 0 && pwrite(fd, m, sizeof(m), 0) == sizeof(m) && !fsync(fd)) ok = 0;
		if (fd >= 0) close(fd);
		break;
	}
	if (d) closedir(d);
	return ok;
}

static void restart(int cmd, const char *arg)
{
	sync();
	syscall(SYS_reboot, LINUX_REBOOT_MAGIC1, LINUX_REBOOT_MAGIC2, cmd, arg);
	say("restart failed", errno);
}

static void finish(int code)
{
	umount2(DIR_ "/sys", MNT_DETACH);
	_exit(code);
}

static void choose(int c)
{
	static const char *const st[COUNT] = { "Starting MAKELI OS...", "Opening recovery...", "Opening fastboot...", "Switching off..." };

	draw(c, -1, st[c]);
	say(test ? "test choice" : "choice", c);
	if (test || c == ANDROID) finish(0);
	if (c == RECOVERY) {
		if (request_recovery()) { say("no misc partition", 0); return; }
		restart(LINUX_REBOOT_CMD_RESTART2, "recovery");
	} else if (c == FASTBOOT) restart(LINUX_REBOOT_CMD_RESTART2, "bootloader");
	else restart(LINUX_REBOOT_CMD_POWER_OFF, NULL);
}

static void light(void)
{
	static const char p[] = DIR_ "/sys/class/leds/lcd-backlight/brightness";
	char b[16] = "";
	int fd = open(p, O_RDWR);

	if (fd < 0) return;
	if (read(fd, b, sizeof(b) - 1) > 0 && atoi(b) < 30 && write(fd, "120", 3) < 0) say("backlight", errno);
	close(fd);
}

static void too_long(int s) { (void)s; finish(0); }
static int now_ms(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return (int)(t.tv_sec % 1000000) * 1000 + t.tv_nsec / 1000000;
}
static int now(void) { return now_ms() / 1000; }

int main(int argc, char **argv)
{
	struct pollfd in[16];
	int maxx[16], maxy[16], x[16], y[16], n = 0, sel = ANDROID, touched = 0, shown = -2, end, dirty = 1;
	char p[300];

	test = argc > 1 && !strcmp(argv[1], "test");
	mkdir(DIR_, 0755);
	mkdir(DIR_ "/sys", 0755);
	mknod(DIR_ "/kmsg", S_IFCHR | 0600, makedev(1, 11));
	signal(SIGALRM, too_long);
	alarm(HARD_LIMIT);
	if (mount("sysfs", DIR_ "/sys", "sysfs", 0, NULL)) { say("sysfs", errno); return 1; }

	fbfd = node(DIR_ "/sys/class/graphics/fb0/dev", "fb0", S_IFCHR);
	if (fbfd < 0 || ioctl(fbfd, FBIOGET_VSCREENINFO, &vi) || ioctl(fbfd, FBIOGET_FSCREENINFO, &fi) || vi.bits_per_pixel != 32) {
		say("no usable screen", errno);
		finish(1);
	}
	W = vi.xres;
	H = vi.yres;
	fbmem = mmap(NULL, (size_t)fi.line_length * vi.yres_virtual, PROT_READ | PROT_WRITE, MAP_SHARED, fbfd, 0);
	canvas = malloc((size_t)W * H * 4);
	if (fbmem == MAP_FAILED || !canvas) { say("screen memory", errno); finish(1); }

	for (int i = 0; i < 16; i++) {
		struct input_absinfo a;
		char name[16];
		int fd;

		snprintf(p, sizeof(p), DIR_ "/sys/class/input/event%d/dev", i);
		snprintf(name, sizeof(name), "event%d", i);
		fd = node(p, name, S_IFCHR);
		if (fd < 0) continue;
		maxx[n] = ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &a) ? 0 : a.maximum;
		maxy[n] = ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &a) ? 0 : a.maximum;
		x[n] = y[n] = -1;
		in[n].fd = fd;
		in[n++].events = POLLIN;
	}
	say("inputs", n);
	light();

	end = now() + WAIT_FIRST;
	for (;;) {
		int left = end - now(), press = 0;

		if (left <= 0) choose(ANDROID);
		if (dirty || (!touched && left != shown)) {
			draw(sel, touched ? -1 : left, NULL);
			shown = left;
			dirty = 0;
		}
		if (poll(in, n, 200) <= 0) continue;
		for (int i = 0; i < n; i++) {
			struct input_event e;

			if (in[i].revents & (POLLERR | POLLHUP | POLLNVAL)) in[i].fd = -1;
			if (!(in[i].revents & POLLIN)) continue;
			while (read(in[i].fd, &e, sizeof(e)) == sizeof(e)) {
				if (e.type == EV_KEY && e.value == 1 && (e.code == KEY_VOLUMEUP || e.code == KEY_VOLUMEDOWN)) {
					sel = (sel + (e.code == KEY_VOLUMEUP ? COUNT - 1 : 1)) % COUNT;
					press = 1;
				} else if (e.type == EV_KEY && e.value == 1 && e.code == KEY_POWER) {
					choose(sel);
					press = 1;
				} else if (e.type == EV_ABS && e.code == ABS_MT_POSITION_X && maxx[i]) x[i] = e.value;
				else if (e.type == EV_ABS && e.code == ABS_MT_POSITION_Y && maxy[i]) y[i] = e.value;
				else if (e.type == EV_SYN && e.code == SYN_REPORT && x[i] >= 0 && y[i] >= 0) {
					/* A tap selects; tapping the selected entry again starts it. */
					static int last;
					int ty = (long)y[i] * H / (maxy[i] + 1), ms = now_ms();
					int fresh = !last || ms - last > 250;

					last = ms ? ms : 1;
					x[i] = y[i] = -1;
					if (!fresh) continue;
					press = 1;
					for (int k = 0; k < COUNT; k++)
						if (ty >= row_y(k) && ty < row_y(k) + row_h()) {
							if (k == sel && touched) choose(k);
							sel = k;
						}
				}
			}
		}
		if (press) {
			touched = dirty = 1;
			end = now() + WAIT_IDLE;
		}
	}
}
