#!/bin/bash
# Build MediaTek connectivity modules (wmt_drv, bt_drv, wmt_chrdev_wifi,
# wlan_drv_gen4m, gps_drv, fmradio_drv) against our kernel.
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
# gen4m has no -poker branch; Pie-9-release-POBS is Motorola's Android 9 one
WLAN_BRANCH=${WLAN_BRANCH:-Pie-9-release-POBS}
SRC=$(realpath -m "${CONN_SRC:-conn-src}")
GH=https://github.com/MotorolaMobilityLLC/vendor-mediatek-kernel_modules-connectivity

mkdir -p "$DEST" "$SRC"
clone() { # <repo> <branch> <dir>
  [ -d "$SRC/$3" ] || git clone -q --depth=1 -b "$2" "$GH-$1" "$SRC/$3"
  echo "$3: $(git -C "$SRC/$3" rev-parse HEAD) ($2)"
}
for r in common bt-mt66xx gps fmradio; do clone $r "$BRANCH" $r; done
# Wi-Fi pair from one branch: gen4m needs update_driver_loaded_status(),
# which only the POBS wlan-adaptor exports
clone wlan-adaptor "$WLAN_BRANCH" wlan-adaptor
clone wlan-core-gen4m "$WLAN_BRANCH" gen4m

# wlan-adaptor includes $(TOP)/vendor/mediatek/kernel_modules/connectivity/common
TOP=$SRC/top
mkdir -p "$TOP/vendor/mediatek/kernel_modules/connectivity"
ln -sfn "$SRC/common" "$TOP/vendor/mediatek/kernel_modules/connectivity/common"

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

MODS="common/wmt_drv bt-mt66xx/bt_drv"

# Wi-Fi. A failure here must not lose the BT modules above.
wifi() {
  # wmt_chrdev_wifi: /dev/wmtWifi, the Wi-Fi on/off switch the HAL writes to
  make -C "$K" "${KARGS[@]}" M="$SRC/wlan-adaptor" TOP="$TOP" \
    KBUILD_EXTRA_SYMBOLS="$SRC/common/Module.symvers" \
    -j"$(nproc)" modules || return 1
  # wlan_drv_gen4m: options as the stock module (CONNAC chip, AXI bus, WMT),
  # WLAN_CHIP_ID=6765 adds os/linux/plat/mt6765/plat_priv.c (MT6761 is in that
  # family), which opens the EMI MPU window for the Wi-Fi DMA rings in
  # wifi-reserve-memory. Without it the chip hits an EMI MPU read violation
  # and wlanProbe fails. Stock imports emi_mpu_set_protection, so has it too.
  # matching vendor init.wlan_drv.rc: wlan_drv_${ro.vendor.wlan.gen}.ko
  make -C "$K" "${KARGS[@]}" M="$SRC/gen4m" \
    CONFIG_MTK_COMBO_WIFI_HIF=axi MODULE_NAME=wlan_drv_gen4m \
    MTK_COMBO_CHIP=CONNAC MTK_ANDROID_WMT=y WIFI_IP_SET=1 \
    WLAN_CHIP_ID=6765 \
    KBUILD_EXTRA_SYMBOLS="$SRC/common/Module.symvers $SRC/wlan-adaptor/Module.symvers" \
    -j"$(nproc)" modules || return 1
  MODS="$MODS wlan-adaptor/wmt_chrdev_wifi gen4m/wlan_drv_gen4m"
}
wifi || echo "::warning::Wi-Fi modules failed to build"

# GPS (/dev/stpgps) and FM radio (/dev/fm), both on top of wmt_drv. Vendor
# init insmods both from /vendor/lib/modules. FM chip comes from the kernel
# config (CONFIG_MTK_FM_CHIP="MT6631_FM", as stock).
for m in gps:gps_drv fmradio:fmradio_drv; do
  d=${m%%:*}
  if make -C "$K" "${KARGS[@]}" M="$SRC/$d" TOP="$TOP" \
      KBUILD_EXTRA_SYMBOLS="$SRC/common/Module.symvers" \
      -j"$(nproc)" modules; then
    MODS="$MODS $d/${m#*:}"
  else
    echo "::warning::$d module failed to build"
  fi
done

for m in $MODS; do
  "${CROSS_COMPILE}strip" --strip-debug -o "$DEST/$(basename $m).ko" "$SRC/$m.ko"
done
ls -l "$DEST"
for f in "$DEST"/*.ko; do
  echo "$(basename "$f"): $("${CROSS_COMPILE}objcopy" -O binary --only-section=.modinfo "$f" /dev/stdout | tr '\0' '\n' | grep -E '^vermagic=')"
done
