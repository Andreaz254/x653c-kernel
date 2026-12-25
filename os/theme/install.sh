#!/sbin/sh
# Install (or undo) MAKELI's system theme from TWRP.
#   install.sh <folder> install|undo
# <folder>: apk/ (patched apps), pal/ (palette overlays), sysmap.txt
# (package path). The original apps are kept beside this in orig/.
D=$1; M=$2; S=/system_root; V=/vendor
[ -d $S/system ] || S=/mnt/system_root; [ -d $S/system ] || { mkdir -p /system_root; mount /system_root; S=/system_root; }
grep -q " $V " /proc/mounts || mount $V
mount -o remount,rw $S && mount -o remount,rw $V || { echo "cannot write"; exit 1; }
[ -d $S/system/priv-app ] && [ -d $V/overlay ] || { echo "system not mounted"; exit 1; }
sum() { sha1sum < "$1" | cut -c1-40; }
# Overwrite in place: owner, mode and SELinux label stay.
put() { cat "$1" > "$2" && [ "$(sum "$1")" = "$(sum "$2")" ]; }
bad=0
if [ "$M" = install ]; then
	mkdir -p $D/orig
	while read p f; do
		[ -f $D/apk/$p.apk ] || continue
		[ -f $D/orig/$p.apk ] || cp $S$f $D/orig/$p.apk || { echo "no backup of $p, stopping"; exit 1; }
		if put $D/apk/$p.apk $S$f; then echo "ok $p"; else echo "FAILED $p"; put $D/orig/$p.apk $S$f; bad=1; fi
	done < $D/sysmap.txt
	for f in $D/pal/*.apk; do
		t=$V/overlay/${f##*/}
		cp $f $t && chown 0:0 $t && chmod 644 $t && chcon u:object_r:vendor_overlay_file:s0 $t || bad=1
	done
elif [ "$M" = undo ]; then
	while read p f; do [ -f $D/orig/$p.apk ] && { put $D/orig/$p.apk $S$f && echo "restored $p" || bad=1; }; done < $D/sysmap.txt
	rm -f $V/overlay/Makeli*.apk
else echo "install or undo?"; exit 1; fi
sync
ls -laZ $V/overlay | grep Makeli; df -h $S $V | tail -2
mount -o remount,ro $S; mount -o remount,ro $V
[ $bad = 0 ] && echo DONE || echo "DONE WITH ERRORS"
