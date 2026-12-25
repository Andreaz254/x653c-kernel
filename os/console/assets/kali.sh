#!/system/bin/sh
# Enter the Kali system (chroot), or run one command in it. Needs root.
R=/data/local/nhsystem/kali-armhf
[ "$(id -u)" = 0 ] || { echo "kali: needs root"; exit 1; }
[ -x $R/usr/bin/env ] || { echo "Kali is not installed yet."; exit 1; }
mounted() { grep -q " $1 " /proc/mounts; }
# /data is nosuid,nodev; give only the Kali tree its own mount with both.
mounted $R || { mount -o bind $R $R && mount -o remount,bind,suid,dev,exec $R && /data/adb/ksu/bin/busybox mount --make-rprivate $R; } || exit 1
mounted $R/dev     || mount -o bind /dev $R/dev || exit 1
mounted $R/dev/pts || mount -o bind /dev/pts $R/dev/pts
mounted $R/dev/shm || { mkdir -p $R/dev/shm; mount -t tmpfs -o mode=1777 tmpfs $R/dev/shm; }
mounted $R/proc    || mount -t proc proc $R/proc
mounted $R/sys     || mount -t sysfs sysfs $R/sys
mounted $R/sdcard  || mount -o bind /storage/emulated/0 $R/sdcard 2> /dev/null
[ -s $R/etc/resolv.conf ] || printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > $R/etc/resolv.conf
E="/usr/bin/env -i HOME=/root USER=root LOGNAME=root SHELL=/bin/bash LANG=C.UTF-8 TERM=${TERM:-xterm-256color} PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
if [ $# -eq 0 ]; then exec chroot $R $E /bin/bash -c 'cd; exec bash -l'; fi
exec chroot $R $E /bin/bash -c 'cd; exec "$@"' kali "$@"
