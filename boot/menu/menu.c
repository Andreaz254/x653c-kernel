// SPDX-License-Identifier: GPL-2.0
/*
 * MAKELI boot menu. The kernel runs it once, before it mounts Android
 * (boot/menu/kernel.patch). Exit = start Android. It draws on /dev/fb0 and
 * reads the volume and power keys and the touch screen.
 *
 * "Other systems" lists disk images on the memory card and on a USB drive
 * (it switches the port to host mode and keeps looking for one meanwhile) and
 * starts one live:
 * the image is mounted read-only with a layer in memory on top. Exit code 42
 * then tells the kernel to run this program again as process 1, which hands
 * over to the image's own init.
 *
 * With a file "name.save" next to "name.img" (made by makeli-save in the live
 * system) there is a second entry, which keeps its changes in that file.
 *
 * "menu test" draws and reads input but never restarts the phone.
 * "menu try <folder>" uses a folder as the card and mounts its first image.
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/fb.h>
#include <linux/input.h>
#include <linux/loop.h>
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
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include "font.h"	/* fontdata_8x16 from the kernel's lib/fonts */

#define DIR_ "/makeli"
#define WAIT_FIRST 5	/* seconds before Android starts by itself */
#define WAIT_IDLE 60	/* the same after a key was pressed */
#define HARD_LIMIT 600	/* never keep the phone from starting */

#define OTHER_OS 42	/* exit code, see kernel.patch */
#define VISIBLE 5	/* rows on the screen */
#define MAX_ROWS 33

enum { ANDROID, OTHER, RECOVERY, FASTBOOT, POWEROFF, BACK, IMAGE };
struct row { char name[64], note[40]; uint32_t accent; int id; };
static struct row rows[MAX_ROWS];
static char paths[MAX_ROWS][300];	/* of the images */
static const char *kinds[MAX_ROWS];	/* file system, NULL: cannot start it */
static int saved[MAX_ROWS];	/* start it with its .save file */
static int count, sel, top, in_list;

#define RED 0xff3b4e
#define GREEN 0x00e676
#define BLUE 0x40a0ff
#define TEXT 0xe8ecf4
#define DIM 0x8a93a6
#define PANEL 0x0b0e14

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

static int row_y(int i) { return H * 28 / 100 + i * (H * 11 / 100); }
static int row_h(void) { return H * 95 / 1000; }

static void draw(int left, const char *status)
{
	int m = W / 12, s = W / 180;	/* 4 on a 720 pixel wide screen */
	char b[64];

	if (s < 1) s = 1;
	rect(0, 0, W, H, 0);
	rect(0, 0, W / 3, 6, RED);
	rect(W / 3, 0, W / 3, 6, GREEN);
	rect(W / 3 * 2, 0, W - W / 3 * 2, 6, BLUE);
	text(m, H * 12 / 100, s * 2, RED, "MAKELI");
	text(m, H * 21 / 100, s - 1 ? s - 1 : 1, DIM, in_list ? "OTHER SYSTEMS" : "BOOT MENU");
	if (sel < top) top = sel;
	if (sel >= top + VISIBLE) top = sel - VISIBLE + 1;
	for (int i = 0; i < VISIBLE && top + i < count; i++) {
		const struct row *w = &rows[top + i];
		int y = row_y(i), h = row_h(), on = top + i == sel;
		char n[64];

		snprintf(n, sizeof(n), "%s", w->name);
		if ((int)strlen(n) > (W - 2 * m - 56) / (8 * s)) strcpy(n + (W - 2 * m - 56) / (8 * s) - 2, "..");

		rect(m, y, W - 2 * m, h, on ? w->accent : 0x262c38);
		rect(m + 3, y + 3, W - 2 * m - 6, h - 6, on ? w->accent : PANEL);
		text(m + 28, y + h / 2 - (w->note[0] ? 15 : 8) * s, s, on ? 0 : TEXT, n);
		if (w->note[0])
			text(m + 28, y + h / 2 + 4 * s, s / 2 ? s / 2 : 1, on ? 0 : DIM, w->note);
	}
	if (status) snprintf(b, sizeof(b), "%s", status);
	else if (left >= 0) snprintf(b, sizeof(b), "Starting MAKELI OS in %d", left);
	else snprintf(b, sizeof(b), "Volume: move   Power: select");
	text(m, H * 86 / 100, s / 2 ? s / 2 : 1, TEXT, b);
	text(m, H * 89 / 100, s / 2 ? s / 2 : 1, DIM, status ? "" : left >= 0 ? "Press a volume key to stay here" : "Or tap an entry twice");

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

/* ---- systems on the memory card or a USB drive ---- */
#define OS DIR_ "/os"
#define RAM DIR_ "/ram"
#define NEW DIR_ "/new"
#define SOURCES 2
static struct source {
	const char *dir, *prefix, *live;	/* mounted at, disk name, place in the started system */
	int on;
	char dev[32];		/* mounted partition */
	unsigned int seen;	/* which partitions there were at the last try */
} src[SOURCES] = {
	{ .dir = DIR_ "/card", .prefix = "mmcblk1", .live = "/media/card" },	/* mmcblk0 is the phone's own storage */
	{ .dir = DIR_ "/usb", .prefix = "sd", .live = "/media/usb" },
};
#define CARD src[0].dir

static int put(const char *p, const char *v)
{
	int fd = open(p, O_WRONLY), ok = fd >= 0 && write(fd, v, strlen(v)) > 0;

	if (fd >= 0) close(fd);
	return ok ? 0 : -1;
}

/* The phone cannot see what is plugged in, so the port is switched by hand. */
static void usb_host(int on)
{
	static int is;

	if (is == on || test) return;
	is = on;
	/* the driver waits for this signal from Android's init */
	if (on) put(DIR_ "/sys/module/musb_hdrc/parameters/kernel_init_done", "1");
	if (put(DIR_ "/sys/module/usb20_host/parameters/host_mode", on ? "Y" : "N")) say("usb host", errno);
}

static void source_off(struct source *s)
{
	if (s->on) umount2(s->dir, MNT_DETACH);
	s->on = 0;
	s->seen = 0;
	s->dev[0] = 0;
}

static void sources_off(void)
{
	for (int i = 0; i < SOURCES; i++) source_off(&src[i]);
	usb_host(0);
}

static void finish(int code)
{
	if (code != OTHER_OS) sources_off();
	umount2(DIR_ "/sys", MNT_DETACH);
	_exit(code);
}

static int mount_part(struct source *s, const char *name)
{
	static const char *const fs[] = { "vfat", "exfat", "ext4", NULL };
	char p[300], b[32] = "";
	unsigned int ma, mi;
	int fd;

	snprintf(p, sizeof(p), DIR_ "/sys/class/block/%s/dev", name);
	fd = open(p, O_RDONLY);
	if (fd < 0) return 0;
	if (read(fd, b, sizeof(b) - 1) < 0) b[0] = 0;
	close(fd);
	if (sscanf(b, "%u:%u", &ma, &mi) != 2) return 0;
	unlink(DIR_ "/carddev");
	if (mknod(DIR_ "/carddev", S_IFBLK | 0600, makedev(ma, mi))) return 0;
	for (int i = 0; fs[i]; i++)
		if (!mount(DIR_ "/carddev", s->dir, fs[i], MS_RDONLY | MS_NODEV | MS_NOSUID, i ? NULL : "iocharset=utf8")) {
			snprintf(s->dev, sizeof(s->dev), "%.31s", name);
			return s->on = 1;
		}
	return 0;
}

/* Mount what is there now. Returns whether anything changed. */
static int look(struct source *s)
{
	char names[16][32], best[32] = "";
	unsigned int seen = 0;
	int n = 0, there = 0, was = s->on;
	struct dirent *e;
	DIR *d = opendir(DIR_ "/sys/class/block");

	while (d && (e = readdir(d))) {
		unsigned int h = 5381;

		if (strncmp(e->d_name, s->prefix, strlen(s->prefix)) || strlen(e->d_name) > 31) continue;
		for (const char *c = e->d_name; *c; c++) h = h * 33 + (unsigned char)*c;
		seen += h;
		if (!strcmp(e->d_name, s->dev)) there = 1;
		if (n < 16) strcpy(names[n++], e->d_name);
	}
	if (d) closedir(d);
	if (s->on && !there) source_off(s);
	if (s->on || seen == s->seen) return s->on != was;
	s->seen = seen;
	mkdir(s->dir, 0755);
	/* in order of name: sda, sda1, sda2... Prefer one that holds images. */
	for (int pass = 0; pass < 2 && !s->on; pass++) {
		char last[32] = "";

		if (pass && !best[0]) break;
		if (pass) { mount_part(s, best); break; }
		for (int i = 0; i < n; i++) {
			int k = -1;
			char p[64];

			for (int j = 0; j < n; j++)
				if (strcmp(names[j], last) > 0 && (k < 0 || strcmp(names[j], names[k]) < 0)) k = j;
			if (k < 0) break;
			strcpy(last, names[k]);
			if (!mount_part(s, last)) continue;
			snprintf(p, sizeof(p), "%s/MAKELI", s->dir);
			if (!access(p, F_OK)) break;
			if (!best[0]) strcpy(best, last);
			umount2(s->dir, MNT_DETACH);
			s->on = 0;
			s->dev[0] = 0;
		}
	}
	if (s->on) say(s->dir, 0);
	return s->on != was;
}

static int look_all(void)
{
	int changed = 0;

	for (int i = 0; i < SOURCES; i++) changed |= look(&src[i]);
	return changed;
}

/* The file system inside an image. */
static const char *kind(const char *p)
{
	unsigned char b[2048];
	int fd = open(p, O_RDONLY), n = fd < 0 ? 0 : read(fd, b, sizeof(b));

	if (fd >= 0) close(fd);
	if (n < (int)sizeof(b)) return NULL;
	if (!memcmp(b, "hsqs", 4)) return "squashfs";
	return b[1080] == 0x53 && b[1081] == 0xef ? "ext4" : NULL;
}

static struct row *add(int id, const char *name, const char *note, uint32_t accent)
{
	struct row *w = &rows[count++];

	w->id = id;
	w->accent = accent;
	snprintf(w->name, sizeof(w->name), "%s", name);
	snprintf(w->note, sizeof(w->note), "%s", note);
	return w;
}

static void main_rows(void)
{
	count = sel = top = in_list = 0;
	add(ANDROID, "MAKELI OS", "Start Android", GREEN);
	add(OTHER, "OTHER SYSTEMS", "Memory card or USB drive", BLUE);
	add(RECOVERY, "RECOVERY", "TWRP", BLUE);
	add(FASTBOOT, "FASTBOOT", "Connect to a PC", BLUE);
	add(POWEROFF, "POWER OFF", "", RED);
}

/* dir/name.img -> dir/name.save */
static void save_name(char *b, size_t n, const char *image)
{
	snprintf(b, n, "%.*s.save", (int)(strrchr(image, '.') - image), image);
}

static void image_rows(void)
{
	char keep[64] = "";
	int kept = 0;
	int again = in_list;

	/* the list was refreshed: stay on the same entry */
	if (again && sel < count) { strcpy(keep, rows[sel].name); kept = saved[sel]; }
	count = sel = top = 0;
	in_list = 1;
	for (int i = 0; i < 2 * SOURCES; i++) {
		struct source *s = &src[i / 2];
		char dir[64];
		DIR *d;
		struct dirent *e;

		if (!s->on) continue;
		snprintf(dir, sizeof(dir), "%s%s", s->dir, i & 1 ? "/MAKELI" : "");
		d = opendir(dir);

		while (d && (e = readdir(d)) && count < MAX_ROWS - 2) {
			char *x = strrchr(e->d_name, '.'), note[40], p[310];
			struct stat st;
			int k = count;

			if (!x || x == e->d_name || (strcasecmp(x, ".img") && strcasecmp(x, ".squashfs") && strcasecmp(x, ".iso"))) continue;
			if (snprintf(paths[k], sizeof(paths[k]), "%s/%s", dir, e->d_name) >= (int)sizeof(paths[k])) continue;
			if (stat(paths[k], &st) || !S_ISREG(st.st_mode)) continue;
			kinds[k] = kind(paths[k]);
			snprintf(note, sizeof(note), kinds[k] ? "Try live, %d MB, %s" : "Not made for this phone", (int)(st.st_size >> 20) + 1, i / 2 ? "USB" : "card");
			*x = 0;
			saved[k] = 0;
			add(IMAGE, e->d_name, note, kinds[k] ? GREEN : RED);
			save_name(p, sizeof(p), paths[k]);
			if (!kinds[k] || stat(p, &st) || !S_ISREG(st.st_mode)) continue;
			memcpy(paths[k + 1], paths[k], sizeof(paths[k]));
			kinds[k + 1] = kinds[k];
			saved[k + 1] = 1;
			snprintf(note, sizeof(note), "Keeps changes, %d MB, %s", (int)(st.st_size >> 20), i / 2 ? "USB" : "card");
			add(IMAGE, e->d_name, note, BLUE);
		}
		if (d) closedir(d);
	}
	add(BACK, "BACK", !src[0].on && !src[1].on ? "Plug in a card or USB drive" : count ? "" : "No systems found", BLUE);
	for (int i = 0; again && i < count; i++) if (!strcmp(rows[i].name, keep) && (rows[i].id != IMAGE || saved[i] == kept)) sel = i;
}

static void undo(void)
{
	umount2(NEW, MNT_DETACH);
	umount2(RAM, MNT_DETACH);
	umount2(OS, MNT_DETACH);
}

/* 0: has a program for this phone's processor to start with */
static int check_init(void)
{
	int s = 0;
	pid_t p = fork();

	if (!p) {
		unsigned char b[20] = "";
		int fd;

		if (chroot(NEW) || chdir("/")) _exit(1);
		fd = open("/sbin/init", O_RDONLY);
		if (fd < 0) fd = open("/init", O_RDONLY);
		if (fd < 0 || read(fd, b, sizeof(b)) != sizeof(b)) _exit(1);
		if (b[0] == '#' && b[1] == '!') _exit(0);
		_exit(memcmp(b, "\177ELF\1", 5) || b[18] != 40 ? 2 : 0);	/* 32-bit ARM */
	}
	if (p < 0 || waitpid(p, &s, 0) < 0 || !WIFEXITED(s)) return 1;
	return WEXITSTATUS(s);
}

/* Mount a file with a file system in it. Returns an error text or NULL. */
static const char *attach(const char *file, const char *fs, const char *at, int rw)
{
	struct loop_info64 li;
	const char *err = NULL;
	char p[64];
	int img, ctl, lo = -1, n = -1, mode = (rw ? O_RDWR : O_RDONLY) | O_CLOEXEC;

	mkdir(at, 0755);
	mknod(DIR_ "/loop-control", S_IFCHR | 0600, makedev(10, 237));
	ctl = open(DIR_ "/loop-control", O_RDWR | O_CLOEXEC);
	if (ctl >= 0) n = ioctl(ctl, LOOP_CTL_GET_FREE);
	if (ctl >= 0) close(ctl);
	if (n < 0) { say("loop-control", errno); return "No loop device"; }
	snprintf(p, sizeof(p), DIR_ "/loop%d", n);
	mknod(p, S_IFBLK | 0600, makedev(7, n));
	img = open(file, mode);
	if (img >= 0) lo = open(p, mode);
	if (lo < 0 || ioctl(lo, LOOP_SET_FD, img)) {
		say("loop", errno);
		err = "Cannot read the image";
	} else {
		memset(&li, 0, sizeof(li));
		li.lo_flags = (rw ? 0 : LO_FLAGS_READ_ONLY) | LO_FLAGS_AUTOCLEAR;
		if (ioctl(lo, LOOP_SET_STATUS64, &li)) say("loop status", errno);
		if (mount(p, at, fs, rw ? MS_NOATIME : MS_RDONLY, rw || strcmp(fs, "ext4") ? NULL : "noload")) {
			say("image mount", errno);
			err = "The image is damaged";
			ioctl(lo, LOOP_CLR_FD, 0);
		}
	}
	if (img >= 0) close(img);
	if (lo >= 0) close(lo);
	return err;
}

/* The layer that takes the changes: a .save file or memory. */
static const char *layer(int k)
{
	char p[310];

	mkdir(RAM, 0755);
	if (!saved[k]) return mount("tmpfs", RAM, "tmpfs", 0, "size=60%,mode=755") ? "Cannot make the live layer" : NULL;
	for (int i = 0; i < SOURCES; i++)
		if (!strncmp(paths[k], src[i].dir, strlen(src[i].dir)) &&
		    mount(NULL, src[i].dir, NULL, MS_REMOUNT | MS_NODEV | MS_NOSUID, NULL)) {
			say("remount", errno);
			return "The drive is write-protected";
		}
	save_name(p, sizeof(p), paths[k]);
	return attach(p, "ext4", RAM, 1) ? "The saved changes are damaged" : NULL;
}

/* Mount image k and its layer at NEW. Returns an error text or NULL. */
static const char *prepare(int k)
{
	const char *err;
	int n;

	if (!kinds[k]) return "Not made for this phone";
	mkdir(NEW, 0755);
	err = attach(paths[k], kinds[k], OS, 0);
	if (err) return err;
	err = layer(k);
	if (err) { undo(); return err; }
	mkdir(RAM "/up", 0755);
	mkdir(RAM "/work", 0755);
	if (mount("overlay", NEW, "overlay", 0, "lowerdir=" OS ",upperdir=" RAM "/up,workdir=" RAM "/work")) {
		say("overlay", errno);
		undo();
		return "Cannot make the live layer";
	}
	n = check_init();
	if (n) {
		undo();
		return n == 2 ? "Made for another processor" : "Nothing to start in it";
	}
	return NULL;
}

static void hand_over(void)
{
	static char *const argv[] = { "init", NULL };
	static char *const envp[] = { "HOME=/", "TERM=linux", "PATH=/sbin:/usr/sbin:/bin:/usr/bin", "MAKELI=live", NULL };

	mkdir(NEW "/media", 0755);
	for (int i = 0; i < SOURCES; i++) {
		char p[64];

		snprintf(p, sizeof(p), NEW "%s", src[i].live);
		mkdir(p, 0755);
		/* process 1 is a new start of this program: "on" is not known here */
		if (mount(src[i].dir, p, NULL, MS_MOVE, NULL)) say(src[i].live, errno);
	}
	if (chdir(NEW) || mount(".", "/", NULL, MS_MOVE, NULL) || chroot(".") || chdir("/")) say("new root", errno);
	else {
		execve("/sbin/init", argv, envp);
		execve("/init", argv, envp);
	}
	/* leaving process 1 would crash the kernel: restart to the menu */
	sleep(2);
	restart(LINUX_REBOOT_CMD_RESTART, NULL);
	for (;;) pause();
}

/* Returns a message to show when the choice did not leave the menu. */
static const char *choose(void)
{
	static const char *const st[] = { "Starting MAKELI OS...", "Looking for systems...", "Opening recovery...", "Opening fastboot...", "Switching off...", "", "Starting, please wait..." };
	int c = rows[sel].id;
	const char *err;

	if (st[c][0]) draw(-1, st[c]);
	say(test ? "test choice" : "choice", c);
	switch (c) {
	case OTHER:
		usb_host(1);
		look_all();
		image_rows();
		return NULL;
	case BACK:
		sources_off();
		main_rows();
		return NULL;
	case IMAGE:
		err = prepare(sel);
		if (err) return err;
		if (test) { undo(); return "Test: it would start now"; }
		finish(OTHER_OS);
	}
	if (test || c == ANDROID) finish(0);
	if (c == RECOVERY) {
		if (request_recovery()) { say("no misc partition", 0); return "Recovery is not available"; }
		restart(LINUX_REBOOT_CMD_RESTART2, "recovery");
	} else if (c == FASTBOOT) restart(LINUX_REBOOT_CMD_RESTART2, "bootloader");
	else restart(LINUX_REBOOT_CMD_POWER_OFF, NULL);
	return "That did not work";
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
	int maxy[16], slot[16], n = 0, touched = 0, shown = -2, end, dirty = 1, looked = 0;
	static struct { int down, isnew, y; } s[16][10];	/* fingers on each device */
	const char *msg = NULL;
	char p[300];

	if (getpid() == 1) hand_over();
	test = argc > 1;
	mkdir(DIR_, 0755);
	mkdir(DIR_ "/sys", 0755);
	mknod(DIR_ "/kmsg", S_IFCHR | 0600, makedev(1, 11));
	signal(SIGALRM, too_long);
	alarm(HARD_LIMIT);
	if (mount("sysfs", DIR_ "/sys", "sysfs", 0, NULL)) { say("sysfs", errno); return 1; }

	if (argc > 2 && !strcmp(argv[1], "try")) {
		mkdir(CARD, 0755);
		src[0].on = !mount(argv[2], CARD, NULL, MS_BIND, NULL);
		image_rows();
		for (int i = 0; i < count; i++) printf("%s | %s\n", rows[i].name, rows[i].note);
		for (int i = 0; i < count; i++)
			if (rows[i].id == IMAGE && kinds[i]) {
				msg = prepare(i);
				printf("%s: %s\n", rows[i].name, msg ? msg : "ready");
				fflush(stdout);
				finish(msg ? 1 : OTHER_OS);
			}
		finish(1);
	}
	main_rows();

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
		maxy[n] = ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &a) ? 0 : a.maximum;
		slot[n] = 0;
		in[n].fd = fd;
		in[n++].events = POLLIN;
	}
	say("inputs", n);
	light();
	/* the touch screen stays dead until the first "screen on" (patch 0006) */
	if (ioctl(fbfd, FBIOBLANK, FB_BLANK_UNBLANK)) say("screen on", errno);

	end = now() + WAIT_FIRST;
	for (;;) {
		int left = end - now(), press = 0;

		if (left <= 0) {
			sources_off();
			main_rows();
			choose();
		}
		if (in_list && !test && now() != looked) {
			looked = now();
			if (look_all()) {
				image_rows();
				dirty = 1;
				end = now() + WAIT_IDLE;
			}
		}
		if (dirty || (!touched && left != shown)) {
			draw(touched ? -1 : left, msg);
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
					sel = (sel + (e.code == KEY_VOLUMEUP ? count - 1 : 1)) % count;
					msg = NULL;
					press = 1;
				} else if (e.type == EV_KEY && e.value == 1 && e.code == KEY_POWER) {
					msg = choose();
					press = 1;
				} else if (!maxy[i]) continue;	/* not the touch screen */
				else if (e.type == EV_KEY && e.code == BTN_TOUCH && !e.value) {
					for (int k = 0; k < 10; k++) s[i][k].down = s[i][k].isnew = 0;
				} else if (e.type == EV_ABS && e.code == ABS_MT_SLOT) slot[i] = e.value >= 0 && e.value < 10 ? e.value : 0;
				else if (e.type == EV_ABS && e.code == ABS_MT_TRACKING_ID) {
					if (e.value >= 0 && !s[i][slot[i]].down) s[i][slot[i]].isnew = 1;
					s[i][slot[i]].down = e.value >= 0;
				} else if (e.type == EV_ABS && e.code == ABS_MT_POSITION_Y) s[i][slot[i]].y = e.value;
				else if (e.type == EV_SYN && e.code == SYN_REPORT)
					for (int f = 0; f < 10; f++) {
						/* A tap selects; tapping the selected entry again starts it. */
						int ty = (long)s[i][f].y * H / (maxy[i] + 1);

						if (!s[i][f].isnew) continue;
						s[i][f].isnew = 0;
						press = 1;
						for (int k = 0; k < VISIBLE && top + k < count; k++)
							if (ty >= row_y(k) && ty < row_y(k) + row_h()) {
								int same = top + k == sel && touched;

								sel = top + k;
								msg = same ? choose() : NULL;
								break;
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
