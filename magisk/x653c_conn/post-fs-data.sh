#!/system/bin/sh
# Load our wmt_drv early. The vendor "on boot" insmod may run before Magisk's
# overlay of /vendor/lib/modules is in place and then finds the stock module.
# bt_drv is then loaded by init itself (init.bt_drv.rc, through the overlay)
# once wmt_loader sets vendor.connsys.driver.ready=yes.
# The Wi-Fi pair (wmt_chrdev_wifi, wlan_drv_gen4m) is loaded the same way, by
# init.wlan_drv.rc on that property.
MODDIR=${0%/*}
insmod $MODDIR/system/vendor/lib/modules/wmt_drv.ko 2>/dev/null

# fpsgo.ko is MediaTek's closed xgf_est_slptime hook (one function, no kernel
# struct access). The stock blob only fails on the module_layout CRC, so we
# ship it with that CRC retargeted (scripts/fix-module-layout.py). Vendor init
# insmods it "on init", before this overlay exists, so load it here. Without
# it the built-in fpsgo WARNs on every frame (xgf.c:1082).
insmod $MODDIR/system/vendor/lib/modules/fpsgo.ko 2>/dev/null

# KernelSU (KSU=true) mounts module files only through a metamodule. Without
# one, bind our .ko replacements ourselves, as Magisk's magic mount would.
# This runs before init's property-triggered insmods of bt/wlan/gps/fm.
if [ "$KSU" = true ] && [ ! -e /data/adb/metamodule ]; then
	for f in $MODDIR/system/vendor/lib/modules/*.ko; do
		t=/vendor/lib/modules/${f##*/}
		[ -f "$t" ] && mount -o bind "$f" "$t"
	done
fi
