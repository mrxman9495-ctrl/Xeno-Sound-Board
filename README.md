# XENO SOUND PRO v2.0

Premium gaming soundboard for Free Fire / Free Fire MAX by XENO Technology.
Black obsidian + graphite theme, neon-blue RGB accents, glassmorphism cards,
vector icons (no emoji navigation), smooth press animations.

## Library (ready on install, offline)
- 162 preloaded pads, no empty placeholders:
  - Original Bangla TTS lines written for XENO (132 lines, varied pitch/speed per line) spoken by the
    phone's own Bangla TTS engine: Dipjol-style viral meme, Bangla movie
    funny dialogues, comedy, Facebook memes, natok dialogues, troll,
    reactions, laughing, catchphrases, gaming reactions.
  - Original Bangla voice clips (TTS-made) in Bangla Funny Clips.
  - Original synthesized sounds: laughs, troll horn/drum/whistle, viral
    ding/scratch, wow/shock/clap, booyah fanfare/chime, cartoon
    boing/slide/pop/run, funny death fall/game-over, Hindi dhol/tabla.
- Categories: Bangla Funny Clips, Dipjol-Style Viral Meme, Bangla Movie
  Funny Dialogues, Comedy, Facebook Memes, Natok Dialogues, Troll Sounds,
  Reactions, Laughing, Catchphrases, Gaming Reactions, Hindi Meme Sounds,
  Funny Laughs, Viral Memes, Booyah Sounds, Cartoon Sounds, Funny Death
  Sounds, My Clips + custom categories.
- Search, category cards with clip counts, favorites, playing indicator,
  one-tap play/stop, rename, custom thumbnails.
- No copyrighted meme/movie recordings are bundled. Import your own legal
  clips: MP3/WAV/OGG/M4A, multi-select, unlimited within storage, persistent
  after restart, shown in the floating panel. Record voice in-app too. Expandable sound packs: import a zip of audio files and it becomes a new category.
- Bangla TTS needs the phone's Bangla voice data (Google TTS); install once
  from Settings tab, then it works offline.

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
