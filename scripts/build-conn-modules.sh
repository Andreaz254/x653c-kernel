#!/bin/bash
# Build MediaTek connectivity modules (wmt_drv.ko, bt_drv.ko) against our kernel.
#
# The stock /vendor/lib/modules/*.ko were built against Transsion's kernel,
# whose core structs differ from the public source (223 symbol CRCs differ),
# so they cannot load on our kernel. Rebuild them from MediaTek's open
# connectivity source (published by Motorola, Android 9 branch, which has
# common_main/platform/mt6761.c).
#
# usage: build-conn-modules.sh <kernel-dir (with out/)> <dest-dir>
# needs: ARCH=arm, CROSS_COMPILE set; kernel already built in <kernel-dir>/out
set -eo pipefail

K=$(realpath "$1")
DEST=$(realpath -m "$2")
BRANCH=${CONN_BRANCH:-pie-9.0.0-release-poker}
SRC=$(realpath -m "${CONN_SRC:-conn-src}")
GH=https://github.com/MotorolaMobilityLLC/vendor-mediatek-kernel_modules-connectivity

mkdir -p "$DEST" "$SRC"
for r in common bt-mt66xx; do
  [ -d "$SRC/$r" ] || git clone -q --depth=1 -b "$BRANCH" "$GH-$r" "$SRC/$r"
  echo "$r: $(git -C "$SRC/$r" rev-parse HEAD) ($BRANCH)"
done

KARGS=(
  ARCH=arm CROSS_COMPILE="$CROSS_COMPILE" O="$K/out"
  AUTOCONF_H="$K/out/include/generated/autoconf.h"
  MTK_PLATFORM=mt6761 ARCH_MTK_PROJECT=x653c_h6114go MTK_PROJECT=x653c_h6114go
  TARGET_BUILD_VARIANT=user
)

# wmt_drv: WMT/STP core shared by BT, Wi-Fi, GPS and FM
make -C "$K" "${KARGS[@]}" M="$SRC/common" -j"$(nproc)" modules

# bt_drv: /dev/stpbt, uses wmt_drv's exported symbols
make -C "$K" "${KARGS[@]}" M="$SRC/bt-mt66xx" \
  WMT_SRC_FOLDER="$SRC/common" \
  KBUILD_EXTRA_SYMBOLS="$SRC/common/Module.symvers" \
  -j"$(nproc)" modules

for m in common/wmt_drv bt-mt66xx/bt_drv; do
  "${CROSS_COMPILE}strip" --strip-debug -o "$DEST/$(basename $m).ko" "$SRC/$m.ko"
done
ls -l "$DEST"
for f in "$DEST"/*.ko; do
  echo "$(basename "$f"): $("${CROSS_COMPILE}objcopy" -O binary --only-section=.modinfo "$f" /dev/stdout | tr '\0' '\n' | grep -E '^vermagic=')"
done
