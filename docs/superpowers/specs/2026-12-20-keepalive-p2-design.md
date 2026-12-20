# BiBi 4.7.1-sui.3 SUI/keep-alive P2 hardening — Design

## Intent

Strengthen SUI reconnection and keep-alive lifecycle reliability after the verified background SpeechRecognizer microphone fix in 4.7.1-sui.2. This work must not change RecognitionService or microphone FGS behavior.

## Goals

- Move SUI init/reconnect off main and serialize state; bound retries on binder death.
- Drain SUI process stdout and stderr concurrently and time out process wait without claiming Binder process creation is cancellable.
- Keep watchdog recovery commands outside the monitor lock; recheck owner client before broadcasting; time out subprocess work.
- Ensure ordinary keep-alive FGS independent of watchdog attach; fall back to normal app start if privileged launch fails.
- Prevent SUI backend from being blocked by stale root journal; preserve honest journal cleanup behavior.
- Verify the Shizuku/SUI reflective user-service public no-arg constructor remains present after R8.
- Self-heal unexpected service timeout/destruction with bounded retries; do not retry explicit foreground-start rejection (avoid 2s infinite loop).

## Non-goals

No changes to `AsrRecognitionService`, `RecognitionMicForeground`, microphone FGS, AppOps, default speech recognition service, or user data. No unapproved adb install/system-setting modification.

## Approaches considered

1. Keep current one-shot init and 15-minute/job retries: rejected, it leaves long periods unavailable after binder death.
2. Retry FGS every 2 seconds from onDestroy: rejected, persistent Android background-start rejection produces a loop.
3. Serialized IO init with binder-death reset + bounded retry; one coordinator FGS attempt per pass; rejection suppression plus capped backoff for unexpected service death — chosen. It provides retries where recovery is actionable, without looping on permanent policy rejection.

## Architecture

`SuiPrivilegedBackend` owns synchronized SUI init state and dispatches Shizuku callbacks to IO. `KeepAliveCoordinator` ensures normal FGS independent of watchdog and performs privileged-to-normal fallback. `FloatingKeepAliveService` owns bounded restart scheduling and suppression after explicit rejection. `PrivilegedKeepAliveUserService` snapshots client ownership under lock and executes shell commands outside it with bounded process lifetime.

## Constraints

- Shizuku callback defaults to main; blocking work runs on IO.
- `Sui.init` itself triggers Shizuku received callback; do not treat that callback as proof of daemon restart or unconditionally re-init.
- Remote process creation Binder call is synchronous and not hard preemptible; timeout covers process wait/output drain once created.
- Shell output is bounded; stderr must be drained to prevent child pipe deadlock.
- Normal keep-alive FGS stays `specialUse`; recognition microphone FGS stays untouched.
- `versionCode=183`, `versionName=4.7.1-sui.3`.

## Success checks

Compile, ktlint, unit suite, release build; inspect mapping/dex for public no-arg user-service constructor; inspect FGS manifest types and APK signature/hash. Device testing requires user install; report SUI reconnect and timeout paths as unverified if not actually exercised.
