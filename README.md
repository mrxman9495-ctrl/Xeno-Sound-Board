# XENO Sound Board v1.0

Original XENO soundboard app. Premium dark navy / gold / cyan glass UI, separate logo.

## Features
- Sound pads grid: tap to play, long-press rename/delete
- Preset original Bangla funny voice clips (TTS-made for XENO, no copyrighted clips)
- Add own audio files from storage, record voice clips in-app
- Volume control, stop all
- Floating overlay button + pad panel over games (overlay permission)
- Accessibility Service option: floating panel only, no auto-click/macro/cheat
- Root Mode (default OFF, confirmation): detects KernelSU/Magisk/APatch + su uid=0,
  read-only audio HAL checks (tinymix, loopback hints), honest status.
  No kernel module/exploit, no fake mic injection.

## Honest mic note
Normal Android cannot inject audio into another app's microphone. Sounds play
through the speaker; with game mic ON, teammates hear them. Virtual-mic
routing depends on the device audio HAL and is not faked.

## Warnings
- Temporary root is lost on restart/power-off.
- Misusing root in games can risk account ban.
- Debug-signed build.
