/*
 * makeli-wifi: starts the phone's own Wi-Fi (MediaTek CONSYS in the MT6761)
 * from a Linux system without Android. Does the work of the vendor's
 * wmt_loader, wmt_launcher and wlan_assistant:
 *
 *  1. load the drivers. Our kernel has them inside and only wants to see a file
 *     of that name being loaded, which the phone's vendor partition has.
 *  2. tell the common driver which chip it is.
 *  3. answer its questions about firmware files, for as long as it runs.
 *  4. hand over the calibration (NVRAM) and switch Wi-Fi on; wlan0 appears.
 *
 * The firmware is read from the vendor partition, the calibration from nvdata.
 * Both are only mounted read-only. Messages go to the kernel log.
 */
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#define DIR_ "/run/makeli-wifi"
#define VENDOR DIR_ "/vendor"
#define NVDATA DIR_ "/nvdata"
#define FIRMWARE VENDOR "/firmware"
#define CHIP 0x6761
#define FW_VERSION 0x8a		/* first byte of the version in the file headers */
#define NVRAM_SIZE 2048		/* the file has a checksum after it */

/* wmt_detect.h and wmt_dev.c of the driver */
#define DET_SET_CHIP	_IOW('w', 1, int)
#define DET_SOC_CHIP	_IOR('w', 3, int)
#define DET_INIT	_IOR('w', 4, int)
#define DET_CLEANUP	_IOR('w', 5, int)
#define WMT_STP_MODE	_IOW(0xa0, 5, int)
#define WMT_PATCH_NUM	_IOW(0xa0, 14, int)
#define WMT_PATCH_INFO	_IOW(0xa0, 15, char *)
#define WMT_ROM_PATCH	_IOW(0xa0, 31, char *)
#define STP_BTIF_FM_COMM 0x23	/* the chip is on the BTIF bus, FM goes through it */

struct patch { uint32_t n; uint8_t address[4]; char name[256]; };	/* n: order or type */

static void say(const char *f, ...)
{
	char b[300];
	int n = snprintf(b, sizeof(b), "<4>makeli-wifi: "), fd;
	va_list a;

	va_start(a, f);
	vsnprintf(b + n, sizeof(b) - n, f, a);
	va_end(a);
	puts(b + 3);
	fflush(stdout);
	fd = open("/dev/kmsg", O_WRONLY | O_CLOEXEC);
	if (fd >= 0) { if (write(fd, b, strlen(b)) < 0) { /* nothing to do */ } close(fd); }
}

static void __attribute__((noreturn)) die(const char *what)
{
	say("%s: %s", what, strerror(errno));
	exit(1);
}

/* mount a partition of the phone's own storage by its name */
static int mount_part(const char *name, const char *at)
{
	char p[300], line[128], want[64];
	struct dirent *e;
	DIR *d = opendir("/sys/class/block");
	int found = 0;

	snprintf(want, sizeof(want), "PARTNAME=%s\n", name);
	while (d && !found && (e = readdir(d))) {
		FILE *f;

		if (strncmp(e->d_name, "mmcblk0p", 8)) continue;
		snprintf(p, sizeof(p), "/sys/class/block/%s/uevent", e->d_name);
		if (!(f = fopen(p, "r"))) continue;
		while (fgets(line, sizeof(line), f)) if (!strcmp(line, want)) found = 1;
		fclose(f);
		if (found) snprintf(p, sizeof(p), "/dev/%s", e->d_name);
	}
	if (d) closedir(d);
	if (!found) { errno = ENOENT; return -1; }
	mkdir(at, 0755);
	return mount(p, at, "ext4", MS_RDONLY | MS_NODEV | MS_NOSUID | MS_NOEXEC, "noload");
}

static void load(const char *name)
{
	char p[128];
	int fd;

	snprintf(p, sizeof(p), VENDOR "/lib/modules/%s", name);
	fd = open(p, O_RDONLY | O_CLOEXEC);
	if (fd < 0) die(p);
	if (syscall(SYS_finit_module, fd, "", 0) && errno != EEXIST) die(name);
	close(fd);
}

static int open_dev(const char *p)
{
	int fd = -1;

	for (int i = 0; i < 50 && (fd = open(p, O_RDWR | O_CLOEXEC)) < 0; i++) usleep(100000);
	if (fd < 0) die(p);
	return fd;
}

/*
 * The driver asks which firmware files there are. The headers have the version
 * at 22; at 24 the main patch has count and order in one byte, where a ROM
 * patch has only an address, and its type at 31. The first address byte is not
 * part of the address.
 */
static int patches(int wmt, int rom)
{
	const char *want = rom ? "soc1_0_ram_" : "soc1_0_patch_";
	struct dirent *e;
	DIR *d = opendir(FIRMWARE);
	int sent = 0, bad = 0;

	while (d && (e = readdir(d))) {
		uint8_t h[32];
		struct patch p = { 0 };
		size_t len = strlen(e->d_name);
		int fd, n;

		if (strncmp(e->d_name, want, strlen(want)) || len < 8 || strcmp(e->d_name + len - 8, "_hdr.bin")) continue;
		if ((fd = openat(dirfd(d), e->d_name, O_RDONLY | O_CLOEXEC)) < 0) continue;
		n = read(fd, h, sizeof(h));
		close(fd);
		if (n != (int)sizeof(h) || h[22] != FW_VERSION) continue;
		memcpy(p.address, h + 24, 4);
		p.address[0] = 0;
		snprintf(p.name, sizeof(p.name), "%s", e->d_name);
		if (rom) {
			if (!(h[27] & 0xf0) || h[31] > 5) continue;
			p.n = h[31];
			bad |= ioctl(wmt, WMT_ROM_PATCH, &p) < 0;
		} else {
			p.n = h[24] & 0xf;
			if (!sent) bad |= ioctl(wmt, WMT_PATCH_NUM, h[24] >> 4) < 0;
			bad |= ioctl(wmt, WMT_PATCH_INFO, &p) < 0;
		}
		say("%s %s, %s %u", rom ? "ROM patch" : "patch", p.name, rom ? "type" : "number", p.n);
		sent++;
	}
	if (d) closedir(d);
	return sent && !bad ? 0 : -1;
}

static void answer(int wmt)
{
	struct pollfd p = { .fd = wmt, .events = POLLIN };
	char cmd[256];
	int n, r;

	for (;;) {
		if (poll(&p, 1, -1) < 0) { if (errno == EINTR) continue; die("poll"); }
		if ((n = read(wmt, cmd, sizeof(cmd) - 1)) <= 0) { usleep(20000); continue; }
		cmd[n] = 0;
		if (!strcmp(cmd, "srh_patch")) r = patches(wmt, 0);
		else if (!strcmp(cmd, "srh_rom_patch")) r = patches(wmt, 1);
		else { say("unknown question: %s", cmd); r = -1; }
		if (write(wmt, r ? "fail" : "ok", r ? 4 : 2) < 0) say("answer: %s", strerror(errno));
	}
}

static void put(const char *p, const char *s)
{
	int fd = open(p, O_WRONLY | O_CLOEXEC);

	if (fd < 0 || write(fd, s, strlen(s)) < 0) say("%s: %s", p, strerror(errno));
	if (fd >= 0) close(fd);
}

int main(void)
{
	static const char tag[] = "WR-BUF:NVRAM";
	char nv[sizeof(tag) - 1 + NVRAM_SIZE];
	int det, wmt, fd, chip, have = 0;

	if (!access("/sys/class/net/wlan0", F_OK)) { say("wlan0 is already there"); return 0; }
	mkdir(DIR_, 0755);
	if (mount_part("vendor", VENDOR)) die("vendor partition");
	if (mount_part("nvdata", NVDATA)) say("nvdata partition: %s", strerror(errno));
	else {
		fd = open(NVDATA "/APCFG/APRDEB/WIFI", O_RDONLY | O_CLOEXEC);
		memcpy(nv, tag, sizeof(tag) - 1);
		have = fd >= 0 && read(fd, nv + sizeof(tag) - 1, NVRAM_SIZE) == NVRAM_SIZE;
		if (fd >= 0) close(fd);
		umount(NVDATA);
	}
	put("/sys/module/firmware_class/parameters/path", FIRMWARE);
	put("/sys/class/firmware/timeout", "1");	/* some files are optional and nobody else will bring them */

	load("wmt_drv.ko");
	det = open_dev("/dev/wmtdetect");
	chip = ioctl(det, DET_SOC_CHIP, 0);
	say("chip %#x", chip);
	if (chip != CHIP) { say("not the chip this is for"); return 1; }
	ioctl(det, DET_SET_CHIP, chip);
	ioctl(det, DET_CLEANUP, chip);
	if (ioctl(det, DET_INIT, chip) < 0) die("driver start");
	close(det);

	wmt = open_dev("/dev/stpwmt");
	if (ioctl(wmt, WMT_STP_MODE, STP_BTIF_FM_COMM) < 0) die("bus mode");
	switch (fork()) {
	case -1: die("fork");
	case 0: setsid(); answer(wmt); _exit(1);
	}
	load("wmt_chrdev_wifi.ko");
	load("wlan_drv_gen4m.ko");
	fd = open_dev("/dev/wmtWifi");
	if (!have) say("no calibration, the signal may be weak");
	else if (write(fd, nv, sizeof(nv)) < 0) say("calibration: %s", strerror(errno));
	if (write(fd, "1", 1) < 0) die("switching Wi-Fi on");
	close(fd);
	for (int i = 0; i < 100; i++) {
		if (!access("/sys/class/net/wlan0", F_OK)) { say("wlan0 is ready"); return 0; }
		usleep(100000);
	}
	say("wlan0 did not appear");
	return 1;
}
