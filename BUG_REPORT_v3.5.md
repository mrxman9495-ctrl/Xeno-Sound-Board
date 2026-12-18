# XENO SOUND PRO v3.5 - mic route audit
User test v3.4: Mic Inject ON, all granted, headphone, teammates hear nothing.
Root cause found in code: experimental route bind-mounted edited audio
policy inside the su mount namespace; audioserver runs in init namespace
and never saw it, so policy was never applied (fake ON). Also only one
policy file was edited; Samsung splits primary input routes into an
included file. MicMixer captured default MIC, which after a real policy
change would record the submix loop (feedback), not the real mic.
Fixes: nsenter -t 1 -m mount (init namespace), edit every policy file
with an input route, verify mount visible from init before reporting ON
(fail honestly, Inject OFF), rollback unmounts in init namespace,
MicMixer captures wired/USB/builtin mic device explicitly, new Export
Diagnostic Log button (policy routes, mount verify, dumpsys, routed
device) shareable as text.
Still not proven: teammate audibility needs real Free Fire test. If
verified route still fails, missing dependency is kernel snd-aloop /
vendor HAL virtual capture; safest options: speaker mode, or diagnostic
log to pinpoint HAL behaviour. No restart/flash/anti-cheat bypass.
