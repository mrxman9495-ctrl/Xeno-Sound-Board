# Native components
- xeno_tinymix.c: original minimal ALSA mixer tool (list/set controls).
  CI compiles it with the Android NDK (aarch64-linux-android29, static-ish
  PIE) into app assets (tinymix) and into the module ZIP. Local build:
  $NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android29-clang
  -O2 -pie -o tinymix native/xeno_tinymix.c
- Kernel snd-aloop cannot be built without the exact SM-A075F kernel
  source + config (CONFIG_SND_ALOOP=m) and matching vermagic/signature;
  a mismatched .ko will not load. Module source in module/xeno_virtual_mic
  loads it only if the kernel already ships it (safe no-op otherwise).
