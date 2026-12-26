#!/bin/bash
# Build a live image for the boot menu. Needs root, curl, squashfs-tools,
# qemu-user-static with binfmt, and mmdebstrap for Debian.
# usage: build.sh alpine|debian|void|openwrt|kali|windows-style <out folder>
set -euo pipefail
N=$1; H=$(cd "$(dirname "$0")" && pwd); mkdir -p "$2"; O=$(realpath "$2"); W=$(mktemp -d); R=$W/root
get() { # url sha256 file
	curl -fsSL --retry 5 -o "$3" "$1"; echo "$2  $3" | sha256sum -c
}
in_root() { env -i PATH=/usr/sbin:/usr/bin:/sbin:/bin HOME=/root chroot "$@"; }
# Android kernels only let root and this group use the network
inet() {
	in_root "$R" groupadd -g 3003 inet
	for u in $(cut -d: -f1 "$R/etc/passwd"); do in_root "$R" usermod -aG inet "$u"; done
	in_root "$R" usermod -g inet _apt
}
ALP=3.25.1
get "https://dl-cdn.alpinelinux.org/alpine/v${ALP%.*}/releases/armv7/alpine-minirootfs-$ALP-armv7.tar.gz" \
	8613f913a130001b88e2477f6c032da5c170eb7854aff9a5f3e25c6225235469 "$W/alpine.tgz"

# the terminal and a busybox, static so that they run in every system
T=$W/tools; mkdir "$T"; tar xzf "$W/alpine.tgz" -C "$T"; cp /etc/resolv.conf "$T/etc/"
curl -fsSL --retry 5 -o "$W/font.c" https://raw.githubusercontent.com/torvalds/linux/v4.9/lib/fonts/font_sun12x22.c
sed -n '/fontdata_sun12x22\[/,/^};/p' "$W/font.c" | sed 's/FONTDATAMAX/11264/' > "$T/tmp/font.h"
grep -q '^};' "$T/tmp/font.h"
cp "$H/term.c" "$H/wifi.c" "$T/tmp/"
in_root "$T" apk add -q --no-cache gcc musl-dev linux-headers libvterm-dev libvterm-static busybox-static
in_root "$T" gcc -static -O2 -s -Wall -Wextra -Werror -I/tmp -o /tmp/makeli-term /tmp/term.c -lvterm
in_root "$T" gcc -static -O2 -s -Wall -Wextra -Werror -o /tmp/makeli-wifi /tmp/wifi.c

mkdir "$R"
case $N in
alpine)
	tar xzf "$W/alpine.tgz" -C "$R"; cp /etc/resolv.conf "$R/etc/"
	in_root "$R" apk add -q --no-cache ncurses-terminfo-base htop nano less file mc usbutils wpa_supplicant iw
	try="wifi, htop, mc, nano, lsusb" ;;
debian)
	mmdebstrap --arch=armhf --variant=minbase --keyring=/usr/share/keyrings/debian-archive-keyring.gpg \
		--include=nano,less,procps,htop,mc,usbutils,python3-minimal,wpasupplicant,iw,ca-certificates \
		--dpkgopt='path-exclude=/usr/share/man/*' --dpkgopt='path-exclude=/usr/share/locale/*' \
		--dpkgopt='path-exclude=/usr/share/doc/*' --dpkgopt='path-exclude=/usr/share/info/*' \
		trixie "$R" https://deb.debian.org/debian
	rm -rf "$R"/var/lib/apt/lists/* "$R"/var/cache/apt/*.bin
	inet; try="wifi, htop, mc, nano, python3, dpkg -l" ;;
void)
	get https://repo-default.voidlinux.org/live/current/void-armv7l-musl-ROOTFS-20250202.tar.xz \
		fb55f4d3406d61ddd935a42e327dea9800bc80ba78b7095e11b5ca42c20daa4f "$W/void.txz"
	tar xJf "$W/void.txz" -C "$R"; cp /etc/resolv.conf "$R/etc/"
	in_root "$R" xbps-install -Syu xbps
	in_root "$R" xbps-install -y htop nano less wpa_supplicant iw
	rm -rf "$R"/var/cache/xbps/* "$R"/usr/share/man/* "$R"/usr/share/doc/* "$R"/usr/share/locale/*
	try="wifi, htop, nano, xbps-query -l" ;;
openwrt)
	get https://downloads.openwrt.org/releases/25.12.7/targets/armsr/armv7/openwrt-25.12.7-armsr-armv7-rootfs.tar.gz \
		e934fa5941bf3c2e7c5bf45850e30d22af579b517d3d1c10d751ad227801a0d7 "$W/openwrt.tgz"
	tar xzf "$W/openwrt.tgz" -C "$R"
	rm -rf "$R"/lib/modules/*	# for its own kernel
	try="top, vi, ls /etc/config" ;;
kali|windows-style)	# with a desktop; the second one looks like Windows
	get https://http.kali.org/kali/pool/main/k/kali-archive-keyring/kali-archive-keyring_2025.3_all.deb \
		16e36bff31c149afc2c78ac9281fa5dd18e52dbfc7fd41674b29a4b1686d877e "$W/keyring.deb"
	dpkg-deb -x "$W/keyring.deb" "$W/keyring"
	KEY=$(find "$W/keyring" -path '*keyrings*' -name 'kali-archive-keyring.*' -type f | head -1)
	mmdebstrap --arch=armhf --variant=minbase --keyring="$KEY" --include=ca-certificates,kali-archive-keyring \
		--dpkgopt='path-exclude=/usr/share/man/*' --dpkgopt='path-exclude=/usr/share/doc/*' \
		--dpkgopt='path-exclude=/usr/share/info/*' --dpkgopt='path-exclude=/usr/share/locale/*' \
		kali-rolling "$R" 'deb https://http.kali.org/kali kali-rolling main contrib non-free non-free-firmware'
	# do not start services while installing
	printf '#!/bin/sh\nexit 101\n' > "$R/usr/sbin/policy-rc.d"; chmod 755 "$R/usr/sbin/policy-rc.d"
	cp /etc/resolv.conf "$R/etc/resolv.conf"
	mount -t proc proc "$R/proc"; mount --bind /dev "$R/dev"; mount -t devpts devpts "$R/dev/pts" -o ptmxmode=666,newinstance
	trap 'umount "$R/proc" "$R/dev/pts" "$R/dev"' EXIT
	add() { in_root "$R" /usr/bin/env DEBIAN_FRONTEND=noninteractive apt-get install -yq --no-install-recommends "$@"; }
	KEY=$(find "$R/usr/share/keyrings" -name 'kali-archive-keyring.*' | head -1)
	echo "deb [signed-by=${KEY#"$R"}] https://http.kali.org/kali kali-rolling main contrib non-free non-free-firmware" > "$R/etc/apt/sources.list"
	find "$R/etc/apt/sources.list.d" -type f -delete
	mkdir -p "$R"/usr/share/man/man{1..9}	# without these folders the Java packages fail to install
	in_root "$R" apt-get update -q
	add xvfb xinit x11-xserver-utils xfce4-session xfce4-panel xfwm4 xfdesktop4 xfce4-settings xfce4-terminal thunar \
		dbus-x11 onboard librsvg2-common kali-themes fonts-dejavu-core firefox-esr mousepad ristretto procps psmisc \
		usbutils pciutils kmod e2fsprogs dosfstools nano less htop bash-completion \
		network-manager network-manager-tui network-manager-applet wpasupplicant iw iproute2 iputils-ping firmware-ath9k-htc \
		gcc libc6-dev libx11-dev libxtst-dev libxdamage-dev libx11-6 libxtst6 libxdamage1
	# for USB Wi-Fi sticks with a Ralink chip
	get "https://git.kernel.org/pub/scm/linux/kernel/git/firmware/linux-firmware.git/plain/rt2870.bin?h=20260110" \
		251b8918391eac6415d60dca239e415aad0177e885376f2a17782e64fcbbe317 "$W/rt2870.bin"
	install -Dm644 "$W/rt2870.bin" "$R/usr/lib/firmware/rt2870.bin"
	cp "$H/desk.c" "$R/tmp/"
	in_root "$R" gcc -O2 -s -Wall -Wextra -Werror -o /tmp/makeli-desk /tmp/desk.c -lX11 -lXtst -lXdamage
	# shellcheck disable=SC2086
	[ $N != kali ] || [ -z "${KALI_TOOLS=kali-linux-default}" ] || add $KALI_TOOLS
	if [ $N = windows-style ]; then
		add xfce4-whiskermenu-plugin xfce4-taskmanager galculator xarchiver mpv atril fonts-liberation xdotool \
			libreoffice-writer libreoffice-calc libreoffice-gtk3
		# only the look; the package itself would also bring in sound and power services
		in_root "$R" sh -c 'cd /tmp && apt-get download kali-undercover'
		dpkg-deb -x "$R"/tmp/kali-undercover_*.deb "$W/look"; rm "$R"/tmp/kali-undercover_*.deb
		cp -r "$W/look/usr/share/themes" "$W/look/usr/share/icons" "$R/usr/share/"
		python3 "$H/xpm2x.py" "$R"/usr/share/themes/Windows-10/xfwm4/*.xpm
		mkdir -p "$R/usr/share/makeli/desktop"
		# the part with the logo, for a tall screen
		convert "$W/look/usr/share/kali-undercover/backgrounds/Windows-10.jpg" -crop 972x2160+2249+0 +repage \
			-resize 720x1600 -quality 92 "$R/usr/share/makeli/wallpaper.jpg"
		for f in 2:firefox-esr 3:makeli-wifi 5:libreoffice-writer 6:libreoffice-calc 7:galculator 8:xfce4-taskmanager \
			9:xfce-settings-manager a:xfce4-terminal b:makeli-save c:makeli-report; do
			ln -s "/usr/share/applications/${f#*:}.desktop" "$R/usr/share/makeli/desktop/${f%:*}-${f#*:}.desktop"
		done
	fi
	# small enough to be installed on the phone
	[ $N = kali ] || in_root "$R" /usr/bin/env DEBIAN_FRONTEND=noninteractive apt-get purge -yq --autoremove gcc libc6-dev libx11-dev libxtst-dev libxdamage-dev
	for p in libxtst6 libxdamage1; do in_root "$R" dpkg -s $p > /dev/null; done	# makeli-desk needs them
	mkdir -p "$R/usr/lib/makeli"; mv "$R/tmp/makeli-desk" "$R/usr/lib/makeli/"; rm "$R/tmp/desk.c" "$R/usr/sbin/policy-rc.d"
	inet
	in_root "$R" apt-get clean
	find "${R:?}/var/lib/apt/lists" -type f -delete
	umount "$R/proc" "$R/dev/pts" "$R/dev"; trap - EXIT
	try="wifi, nmap, msfconsole, sqlmap"; [ $N = kali ] || try="wifi, nmtui" ;;
*) echo "unknown system: $N"; exit 1 ;;
esac

# the same start-up, terminal and power commands for all
M=$R/usr/lib/makeli
mkdir -p "$M" "$R/etc/profile.d" "$R/media/card" "$R/root"
rm -f "$R/etc/inittab" "$R/etc/hostname" "$R/etc/resolv.conf"
cp -r "$H/root/." "$R/"
install -m755 "$T/tmp/makeli-term" "$T/tmp/makeli-wifi" "$M/"; install -m755 "$T/bin/busybox.static" "$M/busybox"; chmod 755 "$M/init" "$M/udhcpc" "$R"/usr/local/bin/*
if [ $N = kali ] || [ $N = windows-style ]; then
	cp -r "$H/kali/." "$R/"; [ $N = kali ] || cp -r "$H/$N/." "$R/"
	[ $N = kali ] || for f in "$R"/usr/share/makeli/desktop/*; do in_root "$R" test -e "${f#"$R"}"; done
	chmod 755 "$M/desk" "$M/net" "$R"/usr/local/bin/*
	# a terminal window that fits the screen
	f=$R/etc/xdg/xfce4/terminal/terminalrc; sed -i '/^MiscDefaultGeometry=/d' "$f"
	grep -q '^\[Configuration\]' "$f"; sed -i 's/^\[Configuration\].*/&\nMiscDefaultGeometry=54x36/' "$f"
	in_root "$R" /usr/lib/arm-linux-gnueabihf/glib-2.0/glib-compile-schemas /usr/share/glib-2.0/schemas
fi
echo "$try" > "$M/try"; echo "$N" > "$R/etc/hostname"; : > "$R/etc/resolv.conf"
rm -f "$R"/{sbin,usr/sbin,bin,usr/bin}/{init,reboot,poweroff,halt}
ln -s /usr/lib/makeli/init "$R/sbin/init"
for c in reboot poweroff halt; do printf '#!/bin/sh\nexec /usr/lib/makeli/busybox %s "$@"\n' $c > "$R/sbin/$c"; chmod 755 "$R/sbin/$c"; done

# pictures of it, to look at before trying it on a phone
mkdir -p "$R/dev" "$R/proc"
mount --bind /dev "$R/dev"; mount -t devpts devpts "$R/dev/pts" -o ptmxmode=666,newinstance; mount -t proc proc "$R/proc"; mount -t tmpfs tmpfs "$R/tmp"
off() { umount "$R/tmp" "$R/proc" "$R/dev/pts" "$R/dev" 2>/dev/null || true; }
trap off EXIT
L=/bin/sh; [ ! -e "$R/bin/bash" ] || L=/bin/bash
in_root "$R" /usr/lib/makeli/makeli-term shot /tmp/shell.ppm "exec $L -l" $'cat /etc/hostname\nuname -m\ntype reboot\n'
in_root "$R" /usr/lib/makeli/makeli-term shot /tmp/top.ppm 'command -v htop && exec htop; exec top'
for i in shell top; do cp "$R/tmp/$i.ppm" "$O/$N-$i.ppm"; done
if [ -e "$M/desk" ]; then
	# the desktop, without a phone: Xvfb's screen file is the picture
	mount -t tmpfs run "$R/run"
	(in_root "$R" /usr/bin/env MAKELI_TEST=1 /usr/lib/makeli/desk || true) &
	sleep "${DESK_WAIT:-240}"
	convert "xwd:$R/run/makeli/Xvfb_screen0" "$O/$N-desktop.png" || true
	if [ $N = windows-style ]; then	# do the start button and an icon open something?
		tap() { # x y seconds picture
			in_root "$R" /usr/bin/env DISPLAY=:0 xdotool mousemove "$1" "$2" click 1 || true
			sleep "$3"; convert "xwd:$R/run/makeli/Xvfb_screen0" "$O/$N-$4.png" || true
		}
		tap 36 1564 40 start; tap 600 60 10 closed; tap 70 60 60 icon
	fi
	# a menu entry that needs a terminal
	(in_root "$R" /usr/bin/env DISPLAY=:0 HOME=/root XDG_RUNTIME_DIR=/run/user/0 exo-open --launch TerminalEmulator htop > "$O/$N-term.log" 2>&1 || true) &
	sleep 45
	convert "xwd:$R/run/makeli/Xvfb_screen0" "$O/$N-term.png" || true
	(in_root "$R" /usr/bin/env DISPLAY=:0 HOME=/root XDG_RUNTIME_DIR=/run/user/0 onboard > "$O/$N-onboard.log" 2>&1 || true) &
	sleep 75
	convert "xwd:$R/run/makeli/Xvfb_screen0" "$O/$N-keyboard.png" || true
	in_root "$R" ps axo pid,args > "$O/$N-ps.txt" || true
	cp "$R"/run/makeli/*.log "$O/" || true
	for p in /proc/[0-9]*; do [ "$(readlink "$p/root")" != "$R" ] || kill -9 "${p#/proc/}" 2> /dev/null || true; done
	sleep 3
	umount -l "$R/run"
fi
off; trap - EXIT
rm -rf "$R"/root/.config "$R"/root/.cache "$R"/root/.local "$R"/root/.*history

mksquashfs "$R" "$O/$N.img" -comp xz -b 1M -noappend -no-progress -quiet
ls -l "$O"; sha256sum "$O/$N.img"
