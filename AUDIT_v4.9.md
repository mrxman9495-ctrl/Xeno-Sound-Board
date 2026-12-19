# XENO SOUND PRO v4.9 AudioPolicy audit (SM-A075F, KernelSU, Free Fire com.dts.freefireth)

## Route kept (only route)
Root app_process daemon (uid=0, KernelSU) registers AudioPolicy
MIX_ROLE_INJECTOR + MIX_TYPE_RECORDERS mixes via reflection:
- RULE_MATCH_UID = Free Fire UID only
- RULE_MATCH_UID + capture presets (DEFAULT/MIC/VOICE_COMMUNICATION/
  VOICE_RECOGNITION/UNPROCESSED), voiceCommunicationCaptureAllowed=true
App streams 48kHz stereo PCM16 (real wired mic + clip, ducked, soft-limited)
over localhost socket; daemon writes NON_BLOCKING to injection tracks.

## MODIFY_AUDIO_ROUTING
signature|privileged: normal app cannot hold it (manifest entry alone does
nothing; audit log prints app granted=false). Registration therefore runs
in the root daemon process; audioserver accepted it in user logs
(registerAudioPolicy(instance)=0, track playing). Shell (uid 2000) was not
used: root daemon already proves registration on this device.

## Removed / disabled, with reasons
- Preset-only injector mix: rerouted every app's capture, not FF-only.
- remote_submix bind-mount fallback: edited system audio_policy XML +
  audioserver restart, never proved game capture. Apply path removed;
  rollback/unmount retained only to restore legacy mounts (backup/restore).
- snd-aloop module service route: kernel lacks snd-aloop; dead code path.
- Speaker/remote_submix clip fallback while inject ON: fake success.
- MicMixer (16kHz remote_submix voice loop): wrong format, unused route.
- tinymix: still bundled by CI but unused by AudioPolicy route (diagnostic
  only); removing CI step is cosmetic, left to avoid build churn.

## Honest status (no fake ACTIVE)
OFF -> REGISTERED (policy registered, READY handshake) -> ACTIVE only when
daemon logs INJECTOR MIX STATE name=uid... state=2 (game recording client
matched). UI top pill, gaming card and overlay follow routeState().

## Verification available in terminal log
AUDIT device/Android/API/fingerprint + permission, INJECT target game uids,
INJECTOR selinux, registerAudioPolicy result, MIX STATE, diag-rec recording
clients, INJECTOR PCM total/dropped/underruns/pcmPeak/format.
Real teammate audibility still requires the user's Free Fire voice test;
no log line alone proves the teammate heard a clip.

## PCM fixes
Clip gain 0.9 + mic duck 0.35 + soft limiter (was pinned 32767), bounded
clip queue backpressure (was 696 chunks), daemon 10ms write chunks,
per-track underrun max, dropped bytes counted.

## Backup/restore
v4.9 changes no system audio configuration file. Inject OFF stops daemon
(policy unregisters with process death); legacy policy mounts from older
versions are unmounted + audioserver restarted by rollback.

## MemeMic (XTelegram) check 2026-12-19
Repo has NO LICENSE file (root listing checked): default all-rights-reserved,
so NO code was copied. Only public technique facts were used: shell user
holds MODIFY_AUDIO_ROUTING, UID-targeted AudioPolicy injector, mic recorded
in the privileged service via voice-call path (AEC/NS), start before game
mic opens / toggle mic. v4.10 independently implements that shape with the
existing KernelSU root daemon (uid=0) instead of Shizuku shell: daemon now
captures VOICE_COMMUNICATION mic + AEC/NS and mixes app clip PCM.
