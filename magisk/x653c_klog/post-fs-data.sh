#!/system/bin/sh
# Record the kernel log from early boot, because the MTK ring buffer overwrites
# the boot messages within about a minute. Output: /data/local/tmp/klogs/
D=/data/local/tmp/klogs
KEEP=5          # boots to keep
SECS=900        # record this long per boot

mkdir -p $D
chmod 755 $D
T=$(date +%Y%m%d-%H%M%S)

# previous boot's last kernel log (survives a reboot or panic, if pstore has it)
for f in /sys/fs/pstore/console-ramoops*; do
  [ -f "$f" ] && cat "$f" > "$D/prev-ramoops-$T.txt"
done

# keep only the newest $KEEP of each kind
for p in boot prev-ramoops; do
  ls -t $D/$p-*.txt 2>/dev/null | tail -n +$((KEEP + 1)) | while read -r old; do rm -f "$old"; done
done

# dmesg -w first prints the whole current buffer, then follows new lines
( timeout $SECS dmesg -w > "$D/boot-$T.txt" 2>&1; chmod 644 $D/*.txt ) &
( sleep 5; chmod 644 $D/*.txt ) &
