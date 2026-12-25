#!/system/bin/sh
# Install the official Kali NetHunter system (armhf) on the phone. Run as root:
#   sh install.sh /path/to/kali-nethunter-rootfs-minimal-armhf.tar.xz <sha256>
T=$1; SUM=$2
D=/data/local/nhsystem; R=$D/kali-armhf
BB=/data/adb/ksu/bin/busybox
[ "$(id -u)" = 0 ] || { echo "needs root"; exit 1; }
[ -x $BB ] || { echo "no busybox at $BB"; exit 1; }
[ -e $R ] && { echo "$R already exists; not touching it"; exit 1; }
[ "$($BB sha256sum "$T" | cut -c1-64)" = "$SUM" ] || { echo "checksum does not match"; exit 1; }
free=$(df -k /data | awk 'NR==2{print $4}')
[ "$free" -gt 2000000 ] || { echo "needs 2 GB free on /data"; exit 1; }
mkdir -p $D/.new && chmod 755 $D || exit 1
# Unpack beside the target, so a failed unpack is never mistaken for a system.
$BB xz -dc "$T" | $BB tar -xpf - -C $D/.new || { echo "unpacking failed"; $BB rm -rf $D/.new; exit 1; }
[ -x $D/.new/kali-armhf/usr/bin/bash ] || { echo "unexpected contents"; $BB rm -rf $D/.new; exit 1; }
mv $D/.new/kali-armhf $R && rmdir $D/.new
E=$R/etc
printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\n' > $E/resolv.conf.makeli && $BB rm -f $E/resolv.conf && mv $E/resolv.conf.makeli $E/resolv.conf
echo makeli > $E/hostname
grep -q makeli $E/hosts 2>/dev/null || echo "127.0.0.1 localhost makeli" >> $E/hosts
# Android only lets members of its inet group use the network. apt drops to
# the _apt user, which is not a member, so keep apt as root.
mkdir -p $E/apt/apt.conf.d
echo 'APT::Sandbox::User "root";' > $E/apt/apt.conf.d/01-android
echo "Kali installed in $R"
