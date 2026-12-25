#!/system/bin/sh
# Make more commands available in the terminal. Runs in the background as the
# app's user whenever a shell starts; does nothing when all is in place.
B=$X_BIN/busybox; K=/data/local/nhsystem/kali-armhf
[ "$(id -u)" != 0 ] && command -v su > /dev/null || exit 0
mkdir "$X_BIN/.lock" 2> /dev/null || exit 0
trap 'rmdir "$X_BIN/.lock"' EXIT
mkdir -p "$X_BIN/bb" "$X_BIN/k"
if [ ! -x "$B" ]; then
	su -c 'cat /data/adb/ksu/bin/busybox' > "$B.tmp" && [ -s "$B.tmp" ] && chmod 700 "$B.tmp" && mv "$B.tmp" "$B" || exit 1
fi
cd "$X_BIN/bb" || exit 1
for a in $("$B" --list); do
	# Android has its own, or Kali's is better (busybox finds no DNS servers here)
	case $a in su|sh|ash|login|init|reboot|halt|poweroff|wget|nc|telnet|ftpget|ftpput|tftp|ping|ping6|traceroute|traceroute6|nslookup|whois|ssl_client|arping|dpkg|dpkg-deb|rpm) continue;; esac
	[ -e "$a" ] || [ -e "/system/bin/$a" ] || [ -e "/system/xbin/$a" ] || ln -s ../busybox "$a"
done
cd "$X_BIN/k" || exit 1
su -c "ls $K/usr/local/bin $K/usr/bin $K/usr/sbin $K/usr/games" 2> /dev/null | while read -r a; do
	case $a in ''|*[!A-Za-z0-9._+-]*|su|sudo|sh|bash) continue;; esac
	[ -e "$a" ] || [ -e "../bb/$a" ] || [ -e "/system/bin/$a" ] || [ -e "/system/xbin/$a" ] || ln -s ../kalirun "$a"
done
