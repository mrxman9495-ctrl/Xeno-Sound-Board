# XENO SOUND PRO v3.1

Premium gaming soundboard for Free Fire / Free Fire MAX by XENO Technology.
English-only UI, black obsidian theme, neon blue + purple glass cards,
user logo, Home / Favorites / Gaming / Library / Settings.

## Library
- Empty library, no preset/TTS/bundled sounds. User imports custom clips:
  multi-file, whole folder (recursive), zip sound pack (pack = category),
  in-app recording. MP3/WAV/OGG/M4A/AAC/FLAC, persistent after restart.
- Search, category chips (All, Bangla Funny, Dipjol Memes, Movie Memes,
  Troll, Reactions, Laughing, Gaming, Booyah, My Clips + more), Trending
  cards, favorites, duration, thumbnails, rename/delete.
- No copyrighted audio/images bundled.

## Gaming mode
- Free Fire / MAX install + foreground detect (Usage Access/Accessibility),
  floating draggable panel (category chips, pad grid, volume, STOP ALL,
  pin, mic status), landscape-aware, panel OFF fix (OFF button, bubble
  long-press, notification, Recents swipe).
- Settings: volume, boost, fade-out, stop on game exit, import manager,
  zip auto-extract, overlay opacity/size, permission status, categories,
  cache clear, reset.

## Root Virtual Mic Auto Patch (honest)
- Detects device/Android/arch/kernel/root manager, su uid=0, snd-aloop,
  virtual/loopback policy input, remote_submix, tinymix, module status.
- Root permission asked once and remembered; then one-click Virtual Mic
  Inject option in Gaming.
- Patch ZIP is generated/applied ONLY when genuinely compatible
  (root + snd-aloop + virtual input), with backup, confirmation,
  Verify and Rollback. Otherwise exact missing requirements are shown
  and nothing is flashed. No fake success.
- No game-memory modification, no hook into Free Fire, no anti-cheat bypass.
- Temporary per-boot root is lost on restart; do not restart to flash.

## Build
Kotlin, Android 10+ (minSdk 29), SDK 34, package com.xeno.soundboard,
version 3.1 (code 6). GitHub Actions builds debug APK artifact.

## v3.1 experimental remote_submix route (no snd-aloop)
- When snd-aloop/tinymix are missing but remote_submix HAL loopback is
  present, Inject tries a reversible audio-policy route: backup, edit
  primary-input routes to the remote_submix input only, bind-mount (no
  reboot/flash), restart audioserver, play clips to remote_submix output.
  Rollback unmounts and restores the real mic. Real voice is not mixed in
  while ON. Best effort only; a real voice-chat test is the proof.
- tinymix is not bundled: not needed for the HAL route, and an unverified
  binary would be unsafe. Gaming UI tightened to the reference layout.
