#!/system/bin/sh
# Clean /data unmount at shutdown.
#
# Magisk's magic mount bind-mounts module files (which live on /data)
# read-only over /system and /vendor: our .ko files here, and files from any
# other module. Android's shutdown only unmounts read-write block mounts, so
# these stay and keep /data busy ("Cannot umount /dev/block/dm-0:/data",
# then "umount timeout"). The phone then reboots with /data still mounted,
# and the next boot runs a full fsck.f2fs with quota rebuild over the whole
# partition (about 110 s of a 155 s boot).
#
# Wait (blocking, no polling) for sys.powerctl, which init sets when a
# shutdown or reboot starts, then lazily detach every other mount of the
# /data device so that init's umount of /data succeeds.
(
	# resetprop -w (Magisk, and KernelSU's ksud) blocks until the property
	# changes. Should it ever return early, fall back to a 1 s poll.
	until [ -n "$(getprop sys.powerctl)" ]; do
		resetprop -w sys.powerctl '' || sleep 1
		[ -n "$(getprop sys.powerctl)" ] || sleep 1
	done
	DATADEV=$(awk '$2 == "/data" { print $1; exit }' /proc/mounts)
	[ -n "$DATADEV" ] || exit 0
	awk -v d="$DATADEV" '$1 == d && $2 != "/data" { print $2 }' /proc/mounts |
	while read -r m; do
		umount -l "$m" && echo "x653c: detached $m for a clean /data umount" > /dev/kmsg
	done
) </dev/null >/dev/null 2>&1 &
