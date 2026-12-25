// SPDX-License-Identifier: GPL-2.0
/*
 * Shows an X desktop on the phone's screen. The kernel has no text console, so
 * a normal X server cannot run: Xvfb draws into a file in memory instead. This
 * copies it to /dev/fb0 and passes on touch, USB keyboards and USB mice.
 *
 * Touch: tap = click, hold = right click, drag = drag, two fingers = scroll.
 * Power key: screen off and on. Volume up: on-screen keyboard.
 *
 * usage: makeli-desk <Xvfb screen file>
 */
#include <X11/Xlib.h>
#include <X11/extensions/XTest.h>
#include <X11/extensions/Xdamage.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/fb.h>
#include <linux/input.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#define EVENTS 32
#define SLOTS 10
#define FRAME_MS 33
#define HOLD_MS 600
#define SLOP 14		/* pixels a finger may move in a tap */
#define NOTCH 50	/* pixels for one step of the wheel */

static struct fb_var_screeninfo vi;
static struct fb_fix_screeninfo fi;
static uint8_t *fbmem;
static int fbfd = -1, W, H, page, dark;
static Display *dpy;

static void say(const char *s, int v)
{
	FILE *f = fopen("/dev/kmsg", "w");

	if (!f) return;
	fprintf(f, "makeli-desk: %s %d\n", s, v);
	fclose(f);
}

static int now_ms(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return (int)(t.tv_sec % 1000000) * 1000 + t.tv_nsec / 1000000;
}

static void light(int off)
{
	static const char p[] = "/sys/class/leds/lcd-backlight/brightness";
	static char was[16] = "120";
	int fd = open(p, O_RDWR | O_CLOEXEC);
	char b[16] = "";

	dark = off;
	if (!off && ioctl(fbfd, FBIOBLANK, FB_BLANK_UNBLANK)) say("screen on", errno);
	if (fd >= 0) {
		if (off && read(fd, b, sizeof(b) - 1) > 0 && atoi(b) > 0) snprintf(was, sizeof(was), "%d", atoi(b));
		if (!off && atoi(was) < 30) strcpy(was, "120");
		if (pwrite(fd, off ? "0" : was, off ? 1 : strlen(was), 0) < 0) say("backlight", errno);
		close(fd);
	}
	if (off && ioctl(fbfd, FBIOBLANK, FB_BLANK_POWERDOWN)) say("screen off", errno);
}

static void show(const uint8_t *pix, int stride)
{
	page = (int)vi.yres_virtual >= 2 * H ? !page : 0;
	for (int y = 0; y < H; y++) {
		uint32_t *d = (uint32_t *)(fbmem + (size_t)(page * H + y) * fi.line_length);
		const uint32_t *s = (const uint32_t *)(pix + (size_t)y * stride);

		if (vi.red.offset == 16)
			for (int x = 0; x < W; x++) d[x] = s[x] | 0xff000000u;
		else
			for (int x = 0; x < W; x++) d[x] = 0xff000000u | (s[x] & 0xff00) | (s[x] >> 16 & 255) | (s[x] & 255) << 16;
	}
	vi.xoffset = 0;
	vi.yoffset = page * H;
	vi.activate = FB_ACTIVATE_VBL;
	ioctl(fbfd, FBIOPAN_DISPLAY, &vi);
}

static void click(int b)
{
	XTestFakeButtonEvent(dpy, b, True, 0);
	XTestFakeButtonEvent(dpy, b, False, 0);
}

static void run(const char *cmd)
{
	if (!fork()) {
		setsid();
		close(ConnectionNumber(dpy));
		execl("/bin/sh", "sh", "-c", cmd, NULL);
		_exit(127);
	}
}

/* ---- input ---- */
static struct pollfd in[EVENTS + 1];	/* the last one is X */
static struct dev { int touch, maxx, maxy; } dev[EVENTS];

static void find_inputs(void)
{
	for (int i = 0; i < EVENTS; i++) {
		struct input_absinfo a;
		char p[32];

		if (in[i].fd >= 0) continue;
		snprintf(p, sizeof(p), "/dev/input/event%d", i);
		in[i].fd = open(p, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
		in[i].events = POLLIN;
		if (in[i].fd < 0) continue;
		dev[i].touch = 0;
		if (!ioctl(in[i].fd, EVIOCGABS(ABS_MT_POSITION_X), &a) && a.maximum > 0) {
			dev[i].touch = 1;
			dev[i].maxx = a.maximum;
			ioctl(in[i].fd, EVIOCGABS(ABS_MT_POSITION_Y), &a);
			dev[i].maxy = a.maximum;
		}
		say("input", i);
	}
}

static struct { int down, x, y; } f[SLOTS];
static int slot, fingers;
enum { NONE, PRESSED, DRAG, SCROLL, DONE };
static int st, sx, sy, since;

/* All fingers of one moment are known. */
static void touched(void)
{
	int n = 0, x = 0, y = 0;

	for (int i = 0; i < SLOTS; i++) if (f[i].down) { n++; x += f[i].x; y += f[i].y; }
	if (n) { x /= n; y /= n; }
	if (!n) {
		if (st == PRESSED) click(1);
		if (st == DRAG) XTestFakeButtonEvent(dpy, 1, False, 0);
		st = NONE;
	} else if (st == NONE) {
		st = n > 1 ? SCROLL : PRESSED;
		sx = x; sy = y;
		since = now_ms();
		XTestFakeMotionEvent(dpy, -1, x, y, 0);
	} else if (n > 1 && st == PRESSED) {
		st = SCROLL;
		sy = y;
	} else if (st == SCROLL && n != fingers) {
		sy = y;		/* the middle jumped */
	} else if (st == SCROLL) {
		for (; y - sy >= NOTCH; sy += NOTCH) click(4);
		for (; sy - y >= NOTCH; sy -= NOTCH) click(5);
	} else if (st == PRESSED && (abs(x - sx) > SLOP || abs(y - sy) > SLOP)) {
		st = DRAG;
		XTestFakeButtonEvent(dpy, 1, True, 0);
		XTestFakeMotionEvent(dpy, -1, x, y, 0);
	} else if (st == DRAG) XTestFakeMotionEvent(dpy, -1, x, y, 0);
	fingers = n;
}

static void event(const struct dev *d, const struct input_event *e)
{
	if (e->type == EV_KEY && e->code == KEY_POWER) {
		if (e->value == 1) light(!dark);
	} else if (e->type == EV_KEY && e->code == KEY_VOLUMEUP) {
		if (e->value == 1) run("makeli-keyboard");
	} else if (d->touch) {
		if (e->type == EV_KEY && e->code == BTN_TOUCH && !e->value) for (int i = 0; i < SLOTS; i++) f[i].down = 0;
		if (e->type == EV_ABS && e->code == ABS_MT_SLOT) slot = e->value >= 0 && e->value < SLOTS ? e->value : 0;
		if (e->type == EV_ABS && e->code == ABS_MT_TRACKING_ID) f[slot].down = e->value >= 0;
		if (e->type == EV_ABS && e->code == ABS_MT_POSITION_X) f[slot].x = (long)e->value * W / (d->maxx + 1);
		if (e->type == EV_ABS && e->code == ABS_MT_POSITION_Y) f[slot].y = (long)e->value * H / (d->maxy + 1);
		if (e->type == EV_SYN && e->code == SYN_REPORT && !dark) touched();
	} else if (e->type == EV_REL) {
		if (e->code == REL_X) XTestFakeRelativeMotionEvent(dpy, e->value, 0, 0);
		if (e->code == REL_Y) XTestFakeRelativeMotionEvent(dpy, 0, e->value, 0);
		if (e->code == REL_WHEEL) for (int i = 0; i < abs(e->value); i++) click(e->value > 0 ? 4 : 5);
	} else if (e->type == EV_KEY && e->code >= BTN_LEFT && e->code <= BTN_MIDDLE) {
		static const int b[] = { 1, 3, 2 };

		XTestFakeButtonEvent(dpy, b[e->code - BTN_LEFT], e->value, 0);
	} else if (e->type == EV_KEY && e->code < 248 && e->value < 2)	/* X repeats by itself */
		XTestFakeKeyEvent(dpy, e->code + 8, e->value, 0);
}

static uint32_t be(const uint8_t *p) { return (uint32_t)p[0] << 24 | p[1] << 16 | p[2] << 8 | p[3]; }
static int x_error(Display *d, XErrorEvent *e) { (void)d; (void)e; return 0; }

int main(int argc, char **argv)
{
	int fd, ev, er, major = 1, minor = 1, dirty = 1, drawn = 0, looked = 0, stride;
	struct stat sb;
	uint8_t *shot;
	const uint8_t *pix;
	Damage dmg;

	if (argc < 2) return 2;
	signal(SIGCHLD, SIG_IGN);
	fbfd = open("/dev/fb0", O_RDWR | O_CLOEXEC);
	if (fbfd < 0 || ioctl(fbfd, FBIOGET_VSCREENINFO, &vi) || ioctl(fbfd, FBIOGET_FSCREENINFO, &fi) || vi.bits_per_pixel != 32) {
		say("no usable screen", errno);
		return 1;
	}
	W = vi.xres;
	H = vi.yres;
	fbmem = mmap(NULL, (size_t)fi.line_length * vi.yres_virtual, PROT_READ | PROT_WRITE, MAP_SHARED, fbfd, 0);
	fd = open(argv[1], O_RDONLY | O_CLOEXEC);
	if (fbmem == MAP_FAILED || fd < 0 || fstat(fd, &sb) || sb.st_size < 100) { say("screen file", errno); return 1; }
	shot = mmap(NULL, sb.st_size, PROT_READ, MAP_SHARED, fd, 0);
	if (shot == MAP_FAILED) { say("screen map", errno); return 1; }
	/* XWD header: [0] size, [4] width, [5] height, [11] bits, [12] stride, [19] colours of 12 bytes */
	stride = be(shot + 48);
	pix = shot + be(shot) + be(shot + 76) * 12;
	if ((int)be(shot + 16) < W || (int)be(shot + 20) < H || be(shot + 44) != 32 || pix + (size_t)stride * H > shot + sb.st_size) {
		say("screen format", be(shot + 44));
		return 1;
	}
	dpy = XOpenDisplay(NULL);
	if (!dpy || !XTestQueryExtension(dpy, &ev, &er, &major, &minor) || !XDamageQueryExtension(dpy, &ev, &er)) { say("X", 0); return 1; }
	XSetErrorHandler(x_error);
	dmg = XDamageCreate(dpy, DefaultRootWindow(dpy), XDamageReportNonEmpty);
	XTestGrabControl(dpy, True);
	light(0);
	for (int i = 0; i < EVENTS; i++) in[i].fd = -1;
	in[EVENTS].fd = ConnectionNumber(dpy);
	in[EVENTS].events = POLLIN;
	say("running", 0);

	for (;;) {
		int t = now_ms(), wait = 1000;

		if (t - looked > 2000 || !looked) { find_inputs(); looked = t; }
		if (st == PRESSED && t - since >= HOLD_MS) { click(3); st = DONE; }
		XFlush(dpy);
		while (XPending(dpy)) {
			XEvent e;

			XNextEvent(dpy, &e);
			if (e.type == ev + XDamageNotify) dirty = 1;
		}
		if (dirty && !dark && t - drawn >= FRAME_MS) {
			XDamageSubtract(dpy, dmg, None, None);
			XFlush(dpy);
			show(pix, stride);
			drawn = t;
			dirty = 0;
		}
		if (dirty && !dark) wait = FRAME_MS - (t - drawn) > 1 ? FRAME_MS - (t - drawn) : 1;
		if (st == PRESSED && wait > 50) wait = 50;
		if (poll(in, EVENTS + 1, wait) < 0 && errno != EINTR) return 1;
		if (in[EVENTS].revents & (POLLERR | POLLHUP)) return 0;
		for (int i = 0; i < EVENTS; i++) {
			struct input_event e;

			if (in[i].fd < 0 || !in[i].revents) continue;
			while (read(in[i].fd, &e, sizeof(e)) == sizeof(e)) { event(&dev[i], &e); dirty = 1; }
			if (in[i].revents & (POLLERR | POLLHUP | POLLNVAL)) { close(in[i].fd); in[i].fd = -1; }
			in[i].revents = 0;
		}
	}
}
