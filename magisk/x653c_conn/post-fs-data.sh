#!/system/bin/sh
# Load our wmt_drv early. The vendor "on boot" insmod may run before Magisk's
# overlay of /vendor/lib/modules is in place and then finds the stock module.
# bt_drv is then loaded by init itself (init.bt_drv.rc, through the overlay)
# once wmt_loader sets vendor.connsys.driver.ready=yes.
# The Wi-Fi pair (wmt_chrdev_wifi, wlan_drv_gen4m) is loaded the same way, by
# init.wlan_drv.rc on that property.
MODDIR=${0%/*}
insmod $MODDIR/system/vendor/lib/modules/wmt_drv.ko 2>/dev/null
