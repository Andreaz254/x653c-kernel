// SPDX-License-Identifier: GPL-2.0
/*
 * Terminal with a touch keyboard for the live systems. The phone's kernel has
 * no text console, so this draws on /dev/fb0 and reads /dev/input itself.
 *
 * "makeli-term shot <file.ppm> <command> [text to type]" draws in memory and
 * saves a picture, for testing without a phone.
 */
#include <errno.h>
#include <fcntl.h>
#include <linux/fb.h>
#include <linux/input.h>
#include <poll.h>
#include <pty.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <vterm.h>
#include "font.h"	/* fontdata_sun12x22 from the kernel's lib/fonts; 0x1a is left, 0x1b right */

#define FW 12
#define FH 22
#define SLOTS 10
#define KROWS 6
#define TOP 48		/* rounded corners and camera */

static struct fb_var_screeninfo vi;
static struct fb_fix_screeninfo fi;
static uint8_t *fbmem;
static uint32_t *canvas;
static int fbfd = -1, W = 720, H = 1600, page, KH, cols, lines, pty = -1;
static VTerm *vt;
static VTermScreen *scr;
static int shift, ctrl, sym, dark;

/* ---- keyboard ---- */
enum { K_SHIFT = 1, K_CTRL, K_SYM, K_ESC, K_TAB, K_BACK, K_ENTER, K_LEFT, K_DOWN, K_UP, K_RIGHT };
struct key { const char *label; int code, sh, sy, w; };
#define C(n, s, y) { NULL, n, s, y, 2 }
static const struct key r0[] = { { "Esc", K_ESC, 0, 0, 3 }, { "Tab", K_TAB, 0, 0, 3 }, { "Ctrl", K_CTRL, 0, 0, 4 }, { "\x1a", K_LEFT, 0, 0, 2 },
	{ "\x19", K_DOWN, 0, 0, 2 }, { "\x18", K_UP, 0, 0, 2 }, { "\x1b", K_RIGHT, 0, 0, 2 }, C('-', '_', '_'), { 0 } };
static const struct key r1[] = { C('1', '!', '!'), C('2', '@', '@'), C('3', '#', '#'), C('4', '$', '$'), C('5', '%', '%'),
	C('6', '^', '^'), C('7', '&', '&'), C('8', '*', '*'), C('9', '(', '('), C('0', ')', ')'), { 0 } };
static const struct key r2[] = { C('q', 'Q', '~'), C('w', 'W', '`'), C('e', 'E', '{'), C('r', 'R', '}'), C('t', 'T', '['),
	C('y', 'Y', ']'), C('u', 'U', '<'), C('i', 'I', '>'), C('o', 'O', '|'), C('p', 'P', '\\'), { 0 } };
static const struct key r3[] = { C('a', 'A', '+'), C('s', 'S', '='), C('d', 'D', '_'), C('f', 'F', '-'), C('g', 'G', '*'),
	C('h', 'H', '&'), C('j', 'J', ':'), C('k', 'K', ';'), C('l', 'L', '"'), C('\'', '"', '\''), { 0 } };
static const struct key r4[] = { { "Shift", K_SHIFT, 0, 0, 3 }, C('z', 'Z', '?'), C('x', 'X', '!'), C('c', 'C', '$'), C('v', 'V', '%'),
	C('b', 'B', '^'), C('n', 'N', '('), C('m', 'M', ')'), { "Del", K_BACK, 0, 0, 3 }, { 0 } };
static const struct key r5[] = { { "Sym", K_SYM, 0, 0, 3 }, C('/', '?', '\\'), { "space", ' ', ' ', ' ', 8 }, C('.', ',', ','), { "Enter", K_ENTER, 0, 0, 5 }, { 0 } };
static const struct key *const kb[KROWS] = { r0, r1, r2, r3, r4, r5 };

static void send_key(const struct key *k)
{
	VTermModifier m = ctrl ? VTERM_MOD_CTRL : VTERM_MOD_NONE;

	switch (k->code) {
	case K_SHIFT: shift = !shift; return;
	case K_CTRL: ctrl = !ctrl; return;
	case K_SYM: sym = !sym; return;
	case K_ESC: vterm_keyboard_key(vt, VTERM_KEY_ESCAPE, m); break;
	case K_TAB: vterm_keyboard_key(vt, VTERM_KEY_TAB, shift ? VTERM_MOD_SHIFT : m); break;
	case K_BACK: vterm_keyboard_key(vt, VTERM_KEY_BACKSPACE, VTERM_MOD_NONE); break;
	case K_ENTER: vterm_keyboard_key(vt, VTERM_KEY_ENTER, VTERM_MOD_NONE); break;
	case K_LEFT: vterm_keyboard_key(vt, VTERM_KEY_LEFT, m); break;
	case K_DOWN: vterm_keyboard_key(vt, VTERM_KEY_DOWN, m); break;
	case K_UP: vterm_keyboard_key(vt, VTERM_KEY_UP, m); break;
	case K_RIGHT: vterm_keyboard_key(vt, VTERM_KEY_RIGHT, m); break;
	default: vterm_keyboard_unichar(vt, sym ? k->sy : shift ? k->sh : k->code, m);
	}
	shift = ctrl = 0;
}

static int row_units(const struct key *k) { int u = 0; for (; k->code; k++) u += k->w; return u; }
static int key_top(int r) { return H - (KROWS - r) * KH - 24; }

static const struct key *key_at(int x, int y)
{
	for (int r = 0; r < KROWS; r++) {
		int u = row_units(kb[r]), at = 0;

		if (y < key_top(r) || y >= key_top(r) + KH) continue;
		for (const struct key *k = kb[r]; k->code; at += k->w, k++)
			if (x < (at + k->w) * W / u) return k;
	}
	return NULL;
}

/* ---- drawing ---- */
static uint32_t pixel(uint32_t c)
{
	uint32_t p = (c >> 16 & 255) << vi.red.offset | (c >> 8 & 255) << vi.green.offset | (c & 255) << vi.blue.offset;
	return vi.transp.length ? p | 0xffu << vi.transp.offset : p;
}

static void rect(int x, int y, int w, int h, uint32_t p)
{
	for (int j = y < 0 ? 0 : y; j < y + h && j < H; j++)
		for (int i = x < 0 ? 0 : x; i < x + w && i < W; i++) canvas[j * W + i] = p;
}

static void glyph(int x, int y, int c, uint32_t fg)
{
	const unsigned char *g = fontdata_sun12x22 + (c & 255) * FH * 2;

	if (x < 0 || y < 0 || x + FW > W || y + FH > H) return;
	for (int r = 0; r < FH; r++) {
		unsigned int b = g[r * 2] << 8 | g[r * 2 + 1];

		for (int i = 0; i < FW; i++) if (b & 0x8000 >> i) canvas[(y + r) * W + x + i] = fg;
	}
}

/* The font has the characters of the old PC code page 437. */
static int cp437(uint32_t u)
{
	static const uint16_t hi[128] = {
		0xc7,0xfc,0xe9,0xe2,0xe4,0xe0,0xe5,0xe7,0xea,0xeb,0xe8,0xef,0xee,0xec,0xc4,0xc5,
		0xc9,0xe6,0xc6,0xf4,0xf6,0xf2,0xfb,0xf9,0xff,0xd6,0xdc,0xa2,0xa3,0xa5,0x20a7,0x192,
		0xe1,0xed,0xf3,0xfa,0xf1,0xd1,0xaa,0xba,0xbf,0x2310,0xac,0xbd,0xbc,0xa1,0xab,0xbb,
		0x2591,0x2592,0x2593,0x2502,0x2524,0x2561,0x2562,0x2556,0x2555,0x2563,0x2551,0x2557,0x255d,0x255c,0x255b,0x2510,
		0x2514,0x2534,0x252c,0x251c,0x2500,0x253c,0x255e,0x255f,0x255a,0x2554,0x2569,0x2566,0x2560,0x2550,0x256c,0x2567,
		0x2568,0x2564,0x2565,0x2559,0x2558,0x2552,0x2553,0x256b,0x256a,0x2518,0x250c,0x2588,0x2584,0x258c,0x2590,0x2580,
		0x3b1,0xdf,0x393,0x3c0,0x3a3,0x3c3,0xb5,0x3c4,0x3a6,0x398,0x3a9,0x3b4,0x221e,0x3c6,0x3b5,0x2229,
		0x2261,0xb1,0x2265,0x2264,0x2320,0x2321,0xf7,0x2248,0xb0,0x2219,0xb7,0x221a,0x207f,0xb2,0x25a0,0xa0 };

	if (u < 127) return u;
	for (int i = 0; i < 128; i++) if (hi[i] == u) return 128 + i;
	switch (u) {
	case 0x2190: return 0x1a; case 0x2191: return 0x18; case 0x2192: return 0x1b; case 0x2193: return 0x19;
	case 0x2018: case 0x2019: return '\''; case 0x201c: case 0x201d: return '"'; case 0x2013: case 0x2014: return '-';
	case 0x2022: return 0x07; case 0x25bc: return 0x1f; case 0x25b2: return 0x1e; case 0x2026: return '.';
	}
	return '?';
}

static uint32_t colour(VTermColor c)
{
	vterm_screen_convert_color_to_rgb(scr, &c);
	return pixel(c.rgb.red << 16 | c.rgb.green << 8 | c.rgb.blue);
}

static void draw(void)
{
	VTermPos cur;
	uint32_t key = pixel(0x0b0e14), edge = pixel(0x262c38), text = pixel(0xe8ecf4), on = pixel(0x00e676);

	vterm_state_get_cursorpos(vterm_obtain_state(vt), &cur);
	rect(0, 0, W, H, pixel(0));
	for (int r = 0; r < lines; r++)
		for (int c = 0; c < cols; c++) {
			VTermPos at = { .row = r, .col = c };
			VTermScreenCell cell;
			uint32_t fg, bg;

			if (!vterm_screen_get_cell(scr, at, &cell)) continue;
			fg = colour(cell.fg);
			bg = colour(cell.bg);
			if (!!cell.attrs.reverse != (r == cur.row && c == cur.col)) { uint32_t t = fg; fg = bg; bg = t; }
			rect(c * FW, TOP + r * FH, FW, FH, bg);
			if (cell.chars[0] && cell.chars[0] != (uint32_t)-1 && cell.chars[0] != ' ')
				glyph(c * FW, TOP + r * FH, cp437(cell.chars[0]), fg);
			if (cell.attrs.underline) rect(c * FW, TOP + r * FH + FH - 2, FW, 1, fg);
		}
	for (int r = 0; r < KROWS; r++) {
		int u = row_units(kb[r]), at = 0;

		for (const struct key *k = kb[r]; k->code; at += k->w, k++) {
			int x = at * W / u, w = (at + k->w) * W / u - x, y = key_top(r);
			int lit = (k->code == K_SHIFT && shift) || (k->code == K_CTRL && ctrl) || (k->code == K_SYM && sym);
			char one[2] = { sym ? k->sy : shift ? k->sh : k->code, 0 };
			const char *l = k->label ? k->label : one;
			int lx = x + (w - (int)strlen(l) * FW) / 2;

			rect(x + 3, y + 3, w - 6, KH - 6, lit ? on : edge);
			rect(x + 5, y + 5, w - 10, KH - 10, lit ? on : key);
			for (int i = 0; l[i]; i++) glyph(lx + i * FW, y + (KH - FH) / 2, l[i], lit ? pixel(0) : text);
		}
	}
	if (fbfd < 0) return;
	page = (int)vi.yres_virtual >= 2 * H ? !page : 0;
	for (int y = 0; y < H; y++)
		memcpy(fbmem + (size_t)(page * H + y) * fi.line_length, canvas + y * W, W * 4);
	vi.xoffset = 0;
	vi.yoffset = page * H;
	vi.activate = FB_ACTIVATE_VBL;
	ioctl(fbfd, FBIOPAN_DISPLAY, &vi);
}

/* ---- the rest ---- */
static void say(const char *s, int v)
{
	int fd = open("/dev/kmsg", O_WRONLY);

	if (fd >= 0) { dprintf(fd, "makeli-term: %s %d\n", s, v); close(fd); }
	fprintf(stderr, "makeli-term: %s %d\n", s, v);
}

static void to_program(const char *s, size_t n, void *u)
{
	(void)u;
	while (n) {
		ssize_t w = write(pty, s, n);

		if (w < 0 && errno == EINTR) continue;
		if (w <= 0) return;
		s += w;
		n -= w;
	}
}

static int now_ms(void)
{
	struct timespec t;

	clock_gettime(CLOCK_MONOTONIC, &t);
	return (int)(t.tv_sec % 1000000) * 1000 + t.tv_nsec / 1000000;
}

/* The power key switches the screen's light. */
static void light(int off)
{
	static const char p[] = "/sys/class/leds/lcd-backlight/brightness";
	int fd = open(p, O_WRONLY);

	dark = off;
	if (fd < 0) return;
	if (write(fd, off ? "0" : "120", off ? 1 : 3) < 0) say("backlight", errno);
	close(fd);
}

static int start(const char *cmd)
{
	struct winsize ws = { .ws_row = lines, .ws_col = cols };
	VTermColor fg, bg, c;
	pid_t p;

	vt = vterm_new(lines, cols);
	vterm_set_utf8(vt, 1);
	vterm_output_set_callback(vt, to_program, NULL);
	scr = vterm_obtain_screen(vt);
	vterm_color_rgb(&fg, 0x00, 0xe6, 0x76);
	vterm_color_rgb(&bg, 0, 0, 0);
	vterm_state_set_default_colors(vterm_obtain_state(vt), &fg, &bg);
	/* red and blue that can be read on black */
	vterm_color_rgb(&c, 0xff, 0x3b, 0x4e);
	vterm_state_set_palette_color(vterm_obtain_state(vt), 1, &c);
	vterm_color_rgb(&c, 0x3a, 0x7b, 0xff);
	vterm_state_set_palette_color(vterm_obtain_state(vt), 4, &c);
	vterm_screen_enable_altscreen(scr, 1);
	vterm_screen_reset(scr, 1);
	p = forkpty(&pty, NULL, NULL, &ws);
	if (!p) {
		setenv("TERM", "xterm-256color", 1);
		setenv("HOME", "/root", 1);
		if (chdir("/root")) {}
		if (cmd) execl("/bin/sh", "sh", "-c", cmd, (char *)NULL);
		else {
			execl("/bin/bash", "-bash", (char *)NULL);
			execl("/bin/sh", "-sh", (char *)NULL);
		}
		_exit(127);
	}
	if (p < 0) { say("no terminal", errno); return -1; }
	fcntl(pty, F_SETFD, FD_CLOEXEC);
	return 0;
}

/* 0: the program has ended */
static int from_program(void)
{
	char b[4096];
	ssize_t n = read(pty, b, sizeof(b));

	if (n < 0 && errno == EINTR) return 1;
	if (n <= 0) return 0;
	vterm_input_write(vt, b, n);
	return 1;
}

static void layout(void)
{
	KH = H * 7 / 100;
	cols = W / FW;
	lines = (key_top(0) - TOP - 8) / FH;
}

static int shot(char **a, int n)
{
	struct pollfd p;
	int end;
	FILE *f;

	vi.red.offset = 16;
	vi.green.offset = 8;
	canvas = calloc((size_t)W * H, 4);
	layout();
	if (!canvas || start(a[1])) return 1;
	p.fd = pty;
	p.events = POLLIN;
	for (end = now_ms() + 3000; now_ms() < end;)
		if (poll(&p, 1, 100) > 0 && !from_program()) break;
	for (const char *c = n > 2 ? a[2] : ""; *c; c++)
		for (int y = key_top(0); y < H; y += 10)
			for (int x = 0; x < W; x += 10) {
				const struct key *k = key_at(x, y);

				if (k && k->code == (*c == '\n' ? K_ENTER : *c)) { send_key(k); x = W; y = H; }
			}
	for (end = now_ms() + 3000; now_ms() < end;)
		if (poll(&p, 1, 100) > 0 && !from_program()) break;
	draw();
	f = fopen(a[0], "wb");
	if (!f) return 1;
	fprintf(f, "P6 %d %d 255\n", W, H);
	for (int i = 0; i < W * H; i++) { fputc(canvas[i] >> 16, f); fputc(canvas[i] >> 8, f); fputc(canvas[i], f); }
	return fclose(f) ? 1 : 0;
}

int main(int argc, char **argv)
{
	struct pollfd in[17];
	int n = 1, dirty = 1, held = -1, next = 0;
	struct { int id, x, y, isnew; } s[SLOTS];
	const struct key *hold = NULL;
	int slot = 0;

	if (argc > 3 && !strcmp(argv[1], "shot")) return shot(argv + 2, argc - 2);

	fbfd = open("/dev/fb0", O_RDWR | O_CLOEXEC);
	if (fbfd < 0 || ioctl(fbfd, FBIOGET_VSCREENINFO, &vi) || ioctl(fbfd, FBIOGET_FSCREENINFO, &fi) || vi.bits_per_pixel != 32) {
		say("no usable screen", errno);
		return 1;
	}
	W = vi.xres;
	H = vi.yres;
	fbmem = mmap(NULL, (size_t)fi.line_length * vi.yres_virtual, PROT_READ | PROT_WRITE, MAP_SHARED, fbfd, 0);
	canvas = malloc((size_t)W * H * 4);
	if (fbmem == MAP_FAILED || !canvas) { say("screen memory", errno); return 1; }
	layout();
	/* the X653C's touch screen stays dead until the first "screen on" (patch 0006) */
	if (ioctl(fbfd, FBIOBLANK, FB_BLANK_UNBLANK)) say("screen on", errno);
	light(0);
	if (start(NULL)) return 1;
	in[0].fd = pty;
	in[0].events = POLLIN;
	for (int i = 0; i < 16; i++) {
		char p[32];
		int fd;

		snprintf(p, sizeof(p), "/dev/input/event%d", i);
		fd = open(p, O_RDONLY | O_NONBLOCK | O_CLOEXEC);
		if (fd < 0) continue;
		in[n].fd = fd;
		in[n++].events = POLLIN;
	}
	say("running, inputs", n - 1);
	for (int i = 0; i < SLOTS; i++) { s[i].id = -1; s[i].x = s[i].y = s[i].isnew = 0; }

	for (;;) {
		if (dirty && !dark) draw();
		dirty = 0;
		if (poll(in, n, hold ? 30 : -1) < 0 && errno != EINTR) return 1;
		if (in[0].revents) {
			/* take all there is before drawing again */
			int end = now_ms() + 40;

			do if (!from_program()) return 0;
			while (now_ms() < end && poll(in, 1, 2) > 0);
			dirty = 1;
		}
		for (int i = 1; i < n; i++) {
			struct input_event e;

			if (in[i].revents & (POLLERR | POLLHUP | POLLNVAL)) in[i].fd = -1;
			if (!(in[i].revents & POLLIN)) continue;
			while (read(in[i].fd, &e, sizeof(e)) == sizeof(e)) {
				if (e.type == EV_KEY && e.value == 1 && e.code == KEY_POWER) { light(!dark); dirty = 1; }
				else if (e.type == EV_KEY && e.value && (e.code == KEY_VOLUMEUP || e.code == KEY_VOLUMEDOWN))
					vterm_keyboard_key(vt, e.code == KEY_VOLUMEUP ? VTERM_KEY_UP : VTERM_KEY_DOWN, VTERM_MOD_NONE);
				else if (e.type == EV_KEY && e.code == BTN_TOUCH && !e.value) {
					for (int k = 0; k < SLOTS; k++) { s[k].id = -1; s[k].isnew = 0; }
					hold = NULL;
				} else if (e.type == EV_ABS && e.code == ABS_MT_SLOT) slot = e.value >= 0 && e.value < SLOTS ? e.value : 0;
				else if (e.type == EV_ABS && e.code == ABS_MT_TRACKING_ID) {
					if (e.value >= 0 && s[slot].id < 0) s[slot].isnew = 1;
					if (e.value < 0 && held == slot) hold = NULL;
					s[slot].id = e.value;
				} else if (e.type == EV_ABS && e.code == ABS_MT_POSITION_X) s[slot].x = e.value;
				else if (e.type == EV_ABS && e.code == ABS_MT_POSITION_Y) s[slot].y = e.value;
				else if (e.type == EV_SYN && e.code == SYN_REPORT)
					for (int k = 0; k < SLOTS; k++) {
						const struct key *q;

						if (!s[k].isnew) continue;
						s[k].isnew = 0;
						if (dark) continue;
						q = key_at(s[k].x, s[k].y);
						if (!q) continue;
						send_key(q);
						dirty = 1;
						hold = q->code > K_SYM ? q : NULL;
						held = k;
						next = now_ms() + 400;
					}
			}
		}
		if (hold && now_ms() >= next) {
			send_key(hold);
			dirty = 1;
			next = now_ms() + 60;
		}
	}
}
