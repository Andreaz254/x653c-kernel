#!/bin/bash
# Build the Alpine terminal image. Needs root, curl, squashfs-tools and
# qemu-user-static with binfmt. usage: build.sh <out folder>
set -euo pipefail
H=$(cd "$(dirname "$0")" && pwd); mkdir -p "$1"; O=$(realpath "$1"); W=$(mktemp -d); R=$W/root
VER=3.25.1; SUM=8613f913a130001b88e2477f6c032da5c170eb7854aff9a5f3e25c6225235469
F=alpine-minirootfs-$VER-armv7.tar.gz
curl -fsSL --retry 5 -o "$W/$F" "https://dl-cdn.alpinelinux.org/alpine/v${VER%.*}/releases/armv7/$F"
echo "$SUM  $W/$F" | sha256sum -c
curl -fsSL --retry 5 -o "$W/font.c" https://raw.githubusercontent.com/torvalds/linux/v4.9/lib/fonts/font_sun12x22.c
mkdir "$R"; tar xzf "$W/$F" -C "$R"
cp /etc/resolv.conf "$R/etc/resolv.conf"

chroot "$R" /sbin/apk add --no-cache libvterm ncurses-terminfo-base htop nano less file mc usbutils
# the terminal, compiled in a copy so that the compiler stays out of the image
cp -a "$R" "$W/dev"
sed -n '/fontdata_sun12x22\[/,/^};/p' "$W/font.c" | sed 's/FONTDATAMAX/11264/' > "$W/dev/tmp/font.h"
grep -q '^};' "$W/dev/tmp/font.h"
cp "$H/term.c" "$W/dev/tmp/"
chroot "$W/dev" /sbin/apk add --no-cache gcc musl-dev linux-headers libvterm-dev
chroot "$W/dev" gcc -O2 -s -Wall -Wextra -Werror -I/tmp -o /tmp/makeli-term /tmp/term.c -lvterm
install -m755 "$W/dev/tmp/makeli-term" "$R/usr/bin/makeli-term"

cp -r "$H/root/." "$R/"
rm "$R/sbin/init"; mv "$R/sbin/init.makeli" "$R/sbin/init"; chmod 755 "$R/sbin/init"
sed -i 's/\r$//' "$R/sbin/init" "$R/etc/inittab" "$R/etc/profile.d/makeli.sh"
mkdir -p "$R/media/card"
: > "$R/etc/resolv.conf"

# pictures of the terminal, to look at before trying it on a phone
mount --bind /dev "$R/dev"; mount -t devpts devpts "$R/dev/pts" -o ptmxmode=666,newinstance; mount -t proc proc "$R/proc"
trap 'umount "$R/proc" "$R/dev/pts" "$R/dev" 2>/dev/null || true' EXIT
chroot "$R" /usr/bin/makeli-term shot /tmp/shell.ppm 'exec sh -l' $'ls /\nuname -m\n'
chroot "$R" /usr/bin/makeli-term shot /tmp/htop.ppm 'exec htop'
chroot "$R" /usr/bin/makeli-term shot /tmp/mc.ppm 'exec mc'
mv "$R"/tmp/*.ppm "$O/"
umount "$R/proc" "$R/dev/pts" "$R/dev"; trap - EXIT
rm -rf "${R:?}"/tmp/* "$R/root/.config" "$R/root/.cache" "$R/root/.local" "$R/root/.ash_history" "$R/var/cache/apk/"*

mksquashfs "$R" "$O/alpine-terminal.img" -comp xz -b 256K -all-root -noappend -no-progress
# the same as ext4, to test the menu on kernels without squashfs
truncate -s 40M "$O/test-ext4.img"
mkfs.ext4 -q -O ^metadata_csum,^orphan_file -d "$R" "$O/test-ext4.img"
ls -l "$O"; sha256sum "$O/alpine-terminal.img"
