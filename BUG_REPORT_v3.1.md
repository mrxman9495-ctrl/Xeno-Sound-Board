# XENO SOUND PRO v3.1 bug audit
Fixed: panel header wrapping (XENO one line), clip name clipping (clean
Voicemod suffix, 2-line ellipsis), MIC chip text, Gaming UI grouped
permissions + patch buttons inside mic card + reference header/status,
inject confirmation, test routed-device report, empty library preserved,
panel OFF preserved, English-only text.
Virtual mic: snd-aloop + system tinymix missing on SM-A075F kernel
6.12.69; bundled native tinymix (CI arm64) added; experimental reversible
remote_submix policy route (backup, bind-mount, audioserver restart,
rollback, no reboot/flash); clips play to remote_submix output.
Not proven: teammate audibility (needs real voice-chat test), Samsung
policy XML structure on device, SELinux bind-mount acceptance.
Kernel module: cannot build snd-aloop.ko without exact kernel source/
config/signature; module source loads it only if kernel ships it.
