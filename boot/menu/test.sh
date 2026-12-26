#!/bin/bash
# Try the menu's way of starting systems, on a PC. Needs root and squashfs-tools.
# usage: test.sh <folder with font.h>
set -euo pipefail
H=$(cd "$(dirname "$0")" && pwd); O=$(realpath "$1"); T=$(mktemp -d)
gcc -O1 -g -fsanitize=address,undefined -Wall -Wextra -I "$O" -o "$T/menu" "$H/menu.c"
mkdir -p "$T/root/sbin" "$T/card/MAKELI"
printf '#!/bin/sh\n# a pretend first program\n' > "$T/root/sbin/init"; chmod 755 "$T/root/sbin/init"
head -c 7300000 /dev/urandom > "$T/root/data"	# more than a few 1 MB blocks, not a round number
sum=$(sha256sum < "$T/root/data")
mksquashfs "$T/root" "$T/card/MAKELI/tiny.img" -comp xz -no-progress -quiet
printf 'not a system' > "$T/card/MAKELI/other.img"
export T sum
for way in "" ram; do
	export way
	unshare -m --propagation private bash -euo pipefail -c '
		r=0; "$T/menu" try "$T/card" $way || r=$?
		[ $r = 42 ]
		# from memory: it must still work without the drive
		if [ -n "$way" ]; then umount -l /makeli/card; mv "$T/card/MAKELI/tiny.img" "$T/gone"; : > "$T/gone"; echo 3 > /proc/sys/vm/drop_caches; fi
		[ "$(sha256sum < /makeli/new/data)" = "$sum" ]
		echo change > /makeli/new/file; [ "$(cat /makeli/new/file)" = change ]
		df -h /makeli/ram; echo "OK: start ${way:-live}"'
done

# installing on a pretend system partition, made like the phone's (no journal)
truncate -s 100M "$T/system.img"
mke2fs -q -t ext4 -O ^has_journal,^metadata_csum,^64bit "$T/system.img"
mkdir "$T/phone"; mount -o loop "$T/system.img" "$T/phone"
mkdir -p "$T/phone/system"; for i in $(seq 40); do head -c 1500000 /dev/urandom > "$T/phone/system/$i"; rm -f "$T/phone/system/$((i - 3))"; done
printf 'not a system' > "$T/card/MAKELI/tiny.img"; mksquashfs "$T/root" "$T/card/MAKELI/tiny.img" -comp xz -no-progress -quiet -noappend
before=$(cd "$T/phone"; find system -type f -exec sha256sum {} + | sort | sha256sum)
export before
same() { [ "$(cd "$T/phone"; find system -type f -exec sha256sum {} + | sort | sha256sum)" = "$before" ]; }
check() { # the file system must be in order each time
	umount "$T/phone"; e2fsck -fn "$T/system.img"; mount -o loop "$T/system.img" "$T/phone"; mount -o remount,ro "$T/phone"; same
}
menu() { unshare -m --propagation private "$T/menu" try "$T/card" "$@"; }
mount -o remount,ro "$T/phone"
menu install "$T/phone"; check
cmp "$T/card/MAKELI/tiny.img" "$T/phone/MAKELI/tiny.img"
if menu install "$T/phone"; then echo "installed twice"; exit 1; fi
unshare -m --propagation private bash -euo pipefail -c '
	r=0; "$T/menu" try "$T/root" phone "$T/phone" || r=$?; [ $r = 42 ]
	[ "$(sha256sum < /makeli/new/data)" = "$sum" ]; echo "OK: start installed"'
sleep 1
menu remove "$T/phone"; check
[ ! -e "$T/phone/MAKELI/tiny.img" ]
# stopped in the middle: nothing half-made is listed and nothing else changes
head -c 30000000 /dev/urandom > "$T/root/data"; mksquashfs "$T/root" "$T/card/MAKELI/tiny.img" -comp xz -no-progress -quiet -noappend
menu install "$T/phone" > "$T/log" 2>&1 &
until [ -s "$T/phone/MAKELI/tiny.img.new" ]; do kill -0 $!; done
pkill -9 -f "$T/menu try"; wait $! || true
sleep 1; mount -o remount,ro "$T/phone"; ls -l "$T/phone/MAKELI"; check
[ -e "$T/phone/MAKELI/tiny.img.new" ]; [ ! -e "$T/phone/MAKELI/tiny.img" ]
menu install "$T/phone"; check	# the next try cleans up
cmp "$T/card/MAKELI/tiny.img" "$T/phone/MAKELI/tiny.img"; [ ! -e "$T/phone/MAKELI/tiny.img.new" ]
echo "OK: interrupted"
# too big for the space that is left
rm -f "$T/card/MAKELI/tiny.img"; head -c 90000000 /dev/urandom > "$T/root/data"; mksquashfs "$T/root" "$T/card/MAKELI/big.img" -comp xz -no-progress -quiet
if menu install "$T/phone"; then echo "installed without space"; exit 1; fi
check; echo "OK: all"
umount "$T/phone"
rm -rf "$T"
