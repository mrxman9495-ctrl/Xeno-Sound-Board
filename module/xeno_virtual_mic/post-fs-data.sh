#!/system/bin/sh
# XENO Virtual Mic - best effort ALSA loopback loader.
# Safe no-op if the kernel does not provide snd-aloop.
MODDIR=${0%/*}
LOG=$MODDIR/xeno_vmic.log
echo "boot $(date)" > "$LOG"
if grep -qi loopback /proc/asound/cards 2>/dev/null; then
  echo "ALSA loopback already present" >> "$LOG"
  exit 0
fi
# Try loading the module if the kernel ships it
modprobe snd-aloop >> "$LOG" 2>&1
for ko in /vendor/lib/modules/snd-aloop.ko /system/lib/modules/snd-aloop.ko \
          /vendor/lib/modules/*aloop*.ko /system/lib/modules/*aloop*.ko; do
  if [ -f "$ko" ]; then
    insmod "$ko" >> "$LOG" 2>&1 && echo "insmod ok: $ko" >> "$LOG"
    break
  fi
done
if grep -qi loopback /proc/asound/cards 2>/dev/null; then
  echo "ALSA loopback loaded" >> "$LOG"
else
  echo "ALSA loopback NOT available on this kernel (CONFIG_SND_ALOOP missing). Virtual mic cannot work on this device." >> "$LOG"
fi
