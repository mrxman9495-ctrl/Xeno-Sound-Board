# XENO Virtual Mic module (experimental)

Best-effort ALSA loopback loader for XENO SOUND PRO.

- Flash in KernelSU / Magisk / APatch, then restart.
- Works ONLY if the kernel provides snd-aloop (CONFIG_SND_ALOOP) AND the
  device audio HAL/policy exposes loopback capture as a microphone input.
- Most stock kernels do not ship snd-aloop; on those devices virtual mic
  is not possible and the app will say so exactly.
- No game memory modification, no anti-cheat bypass.
- Temporary (per-boot) root is lost on restart; re-root before use.
