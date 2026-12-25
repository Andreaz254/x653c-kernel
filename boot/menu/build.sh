#!/bin/bash
# Build the boot menu. usage: build.sh <kernel source> <out folder>
set -euo pipefail
H=$(cd "$(dirname "$0")" && pwd); K=$1; O=$2
mkdir -p "$O"
# the kernel's own 8x16 font, without its kernel headers
sed -n '/fontdata_8x16\[/,/^};/p' "$K/lib/fonts/font_8x16.c" | sed 's/FONTDATAMAX/4096/' > "$O/font.h"
grep -q '^};' "$O/font.h"
"${CC:-arm-linux-gnueabihf-gcc}" -static -Os -s -Wall -Wextra -Werror -I "$O" -o "$O/menu" "$H/menu.c"
ls -l "$O/menu"
printf 'dir /makeli 0755 0 0\nfile /makeli/menu %s 0755 0 0\n' "$(realpath "$O/menu")" > "$O/initramfs.list"
