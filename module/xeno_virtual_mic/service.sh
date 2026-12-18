#!/system/bin/sh
# Record audio policy state for XENO SOUND PRO status detection.
MODDIR=${0%/*}
sleep 20
dumpsys media.audio_policy 2>/dev/null | grep -i -E 'loopback|remote_submix|virtual' > "$MODDIR/policy_hint.txt"
cat /proc/asound/cards > "$MODDIR/asound_cards.txt" 2>/dev/null
