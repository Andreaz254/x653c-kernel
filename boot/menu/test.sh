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
rm -rf "$T"
