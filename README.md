# XENO SOUND PRO v2.1

Premium gaming soundboard for Free Fire / Free Fire MAX by XENO Technology.
Black obsidian + graphite theme, neon-blue RGB accents, glassmorphism cards,
vector icons (no emoji navigation), smooth press animations.

## Library (custom clips first)
- No preset sounds at all: library starts completely empty, no bundled
  audio. User imports his own custom clips only. Upgrading purges all
  preset pads from older versions, imported clips are kept.
- Bulk custom import, easy and persistent after restart:
  - Multi-select audio files (MP3/WAV/OGG/M4A/AAC/FLAC)
  - Whole folder import (recursive) for downloaded clips
  - Zip sound pack import: pack name becomes a new category (expandable)
  - Record voice in-app
- Categories ready for organizing downloads: Bangla Funny Clips,
  Dipjol-Style Viral Meme, Bangla Movie Funny Dialogues, Comedy, Facebook
  Memes, Natok Dialogues, Troll Sounds, Reactions, Laughing, Catchphrases,
  Gaming Reactions, Hindi Meme Sounds, Funny Laughs, Viral Memes, Booyah
  Sounds, Cartoon Sounds, Funny Death Sounds, My Clips + custom categories.
  Import goes into the selected category.
- Search, category cards with counts, favorites, playing indicator,
  rename, custom thumbnails, delete. Imported clips appear in the
  floating gaming panel too.
- No copyrighted recordings are bundled; the user's own downloaded clips
  are added through the import system.

## Free Fire gaming mode
- Detects Free Fire (com.dts.freefireth) and Free Fire MAX
  (com.dts.freefiremax) installed + foreground (Usage Access or
  Accessibility), auto-expands the floating panel in game and minimizes
  it when you leave.
- Floating panel: draggable bubble and panel, minimize/expand, category
  chips, favorites, landscape-aware width, compact so it does not block
  game controls, foreground service with notification.
- Accessibility is only for panel + game detection: no auto-click, macro,
  game memory modification or anti-cheat bypass.

## Headphone / teammate mic (honest status)
With headphones, speaker playback will NOT reach teammates. The only real
route is virtual-mic injection, which needs root + kernel ALSA loopback
(snd-aloop) + an audio HAL/policy virtual input device. Most stock kernels
lack snd-aloop, so on most phones this is not possible.

XENO SOUND PRO investigates instead of faking:
- Root Mode (default OFF, confirmation) detects KernelSU/Magisk/APatch,
  su uid=0, ALSA loopback in /proc/asound/cards + module files, audio
  policy virtual/loopback hints, remote_submix input, tinymix, and module
  install status, then lists exactly what is missing with setup steps.
- Optional KernelSU/Magisk module zip (export from Gaming tab, source in
  module/xeno_virtual_mic/): best-effort snd-aloop loader, safe no-op with
  a log if the kernel does not support it.
- Teammate audibility is only claimed after a real Free Fire voice-chat
  test by the user; the app never claims it beforehand.
- Temporary root is lost on restart. Misusing root in games can risk ban.

## Build
Kotlin native, Android 10+ (minSdk 29), compile/target SDK 34.
GitHub Actions workflow builds the debug APK artifact `xeno-sound-pro-apk`.
Package: com.xeno.soundboard (upgrades v1.0 in place), version 2.0.
