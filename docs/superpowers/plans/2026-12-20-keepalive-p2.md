# BiBi 4.7.1-sui.3 — SUI / keep-alive P2 hardening

> **For agentic workers:** REQUIRED SUB-SKILL: Use subagent-driven-development (recommended) or executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Harden SUI initialization/reconnect, shell execution, watchdog recovery, and normal keep-alive FGS fallback/self-heal without changing verified microphone FGS behavior.

**Architecture:** Serialize SUI state transitions off main, keep watchdog shell work outside monitor locks, and make coordinator FGS starts single-attempt-per-pass. Bound restart retries and suppress retries after explicit system rejection.

**Tech Stack:** Kotlin, Android Service/Foreground Service, Shizuku/SUI API 13.1.5, coroutines/Flow, Java process APIs, Gradle/Android R8.

**Spec:** `docs/superpowers/specs/2026-12-20-keepalive-p2-design.md`

## Global Constraints

- Do not modify `AsrRecognitionService`, `RecognitionMicForeground`, microphone FGS lifecycle, default voice-recognition service, or AppOps.
- Do not run adb install or modify device state without explicit user permission.
- Shizuku binder callbacks dispatch all blocking work to IO; never call `Sui.init` on main.
- SUI shell reader drains stdout and stderr concurrently; process timeout is not claimed to cover a blocking Binder call during process creation.
- FGS restart backoff is bounded and disabled after `service_start_rejected` until a new foreground/user start.
- Keep `versionCode=183`; bump `versionName` to `4.7.1-sui.3`.

## Review Focus

- SUI binder death racing with init and false `Sui.init`/ping — serialized state test and bounded retry; Task 1.
- Binder callbacks are main-thread by default and SUI's own init fires received callback — no self-recursive init/refresh; Task 1.
- stderr pipe fills while stdout is drained — two-reader stress test; Task 2.
- Watchdog client reconnect while recovery command is in flight — owner recheck immediately before broadcast; Task 3.
- FGS rejection causing infinite retry — no retry after explicit rejection; backoff/generation test; Task 4.

---

## Goal

Harden latent keep-alive/SUI failures without changing the verified microphone
foreground behavior of BiBi 4.7.1-sui.2:

1. SUI startup/reconnect work is off the UI thread, serialized, and retried
   safely when the binder is temporarily absent.
2. SUI shell stdout **and stderr** are drained concurrently; process wait has a
   timeout; hung reads cannot hold the coroutine forever.
3. User-service recovery shell commands do not run under the watchdog monitor,
   have a timeout, and cannot broadcast a stale recovery after the owner client
   reconnects.
4. The normal keep-alive FGS is attempted independently of watchdog bind; a
   privileged launch failure gets a normal-start fallback. FGS restart is
   bounded and never loops when Android rejects background FGS start.
5. Stale `root_started` state cannot permanently block a live SUI backend.
6. Release mapping/dex verifies the reflective SUI user-service public no-arg
   constructor remains present (class renaming alone is not a defect).

## Non-goals / constraints

- Do not change `AsrRecognitionService`, `RecognitionMicForeground`, or the
  microphone FGS lifecycle.
- Do not write secure settings/AppOps or change the default recognition service.
- Do not run adb install or modify device state without user permission.
- Do not rely on a Shizuku binder-received callback as the sole SUI reattach
  signal: SUI is pull-driven by `Sui.init`, which itself calls Shizuku's
  `onBinderReceived`; the callback is not a reliable signal of SUI daemon
  reappearance.
- Do not claim a hard total timeout around synchronous binder setup/newProcess;
  timeout bounds remote process output/wait after process creation.

## Current code touched

`App.kt`, `SuiPrivilegedBackend.kt`, `PrivilegedAccessManager.kt`,
`KeepAliveCoordinator.kt`, `FloatingKeepAliveService.kt`,
`PrivilegedKeepAliveUserService.kt`, `app/proguard-rules.pro`,
`OtherSettingsActions.kt`/`OtherSettingsScreen.kt` as needed for async precheck.

## Task 1 — serialized async SUI init, retry and UI precheck

Files: `SuiPrivilegedBackend.kt`, `PrivilegedAccessManager.kt`,
`KeepAliveCoordinator.kt`, and if needed `OtherSettingsActions.kt` /
`OtherSettingsScreen.kt`.

1. `SuiPrivilegedBackend` fields:
   ```kotlin
   private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
   private val initLock = Any()
   private val listenersRegistered = AtomicBoolean(false)
   @Volatile private var initialized = false
   @Volatile private var suiInited = false
   @Volatile private var appContext: Context? = null
   private var retryJob: Job? = null
   ```
   Binder listener references are retained for lifecycle clarity. Keep
   `initialized`, `suiInited`, and `appContext` volatile.
2. `init(context)` returns immediately: store application context, register
   Shizuku listeners once, launch `ensureInitialized(context, notify=true)` on
   IO. Remove the blocking `Sui.init` from `App.onCreate`.
3. `ensureInitialized(context, notify=false): Boolean`:
   - Synchronize all reads/writes of `suiInited` and `initialized` on `initLock`.
   - If not initialized, call `Sui.init(packageName)` under the lock and set
     `suiInited = ok && Shizuku.pingBinder()` (do not leave it true if ping is
     false after an init race).
   - If `suiInited` but `pingBinder()` becomes false, reset `suiInited=false` so
     a later ensure retries (confirmed Shizuku API `Sui.init` reattaches after
     binder death clears Shizuku binder state).
   - Set `initialized` only from a live ping result. Log `sui_init` on attempt
     or availability transition with `available`, `retry`.
   - Outside the lock, when availability transitions false→true and `notify`
     is true, call `KeepAliveCoordinator.refreshRuntime(context)`.
4. Register listeners once:
   - `OnBinderDeadListener`: dispatch to IO scope; under `initLock`, set
     `initialized=false`, `suiInited=false`; log `sui_binder_dead`; call
     `refreshRuntime` only if previously available. Schedule a bounded retry
     sequence at 2s, 5s, 15s; cancel retries once `ensureInitialized` succeeds.
     Do not call `Sui.init` on the callback/main thread.
   - `OnBinderReceivedListener`: **do not unconditionally clear `suiInited`**.
     Since SUI `Sui.init` itself fires this listener, it is not evidence of a
     fresh SUI daemon. Dispatch a quick `ensureInitialized(context, notify=true)`
     on IO; it should no-op if current binder is live, and retry only if ping is
     false. Do not schedule another refresh when no availability transition.
5. `isAvailable()` / `isGranted()` are cached-snapshot queries plus a guarded
   ping/check. Do not call them from main-thread prechecks for a decision that
   must be current. Add `ensureInitialized` calls before SUI `runShell` and
   permission request; perform binder checks on IO.
6. `PrivilegedAccessManager.requestPermission` uses
   `withContext(Dispatchers.IO) { ensureInitialized(context) }` before choosing
   the SUI path; remove the redundant `SuiPrivilegedBackend.init(context)` call
   there (App init has registered listeners already; ensure does the retry).
   Keep `Shizuku.requestPermission` on its expected UI call path after IO ensure.
7. `checkPrivilegedKeepAlivePreconditions` is currently synchronous in the
   Compose confirm callback. Make the enable precheck suspend/async (or add a
   small helper that performs `ensureInitialized` on IO before reading
   `isServiceGranted()/isSuiAvailable()`) so “SUI not initialized yet” is not
   mistaken for “no SUI” on devices also having `su`. Preserve current UI
   pending-permission/result flow. Move `isGranted()`/`checkSelfPermission`
   binder IPC off main in this path.
8. `KeepAliveCoordinator.refreshRuntime` becomes `internal`; `reconcile` is
   already launched on IO and may call `ensureInitialized` there before reading
   SUI availability. Add comment/asserting testable helper that all potentially
   blocking SUI calls in this path stay off main.
9. Checks: unit-test a pure SUI state/retry policy if useful; compile/ktlint;
   no App startup call blocks waiting for Binder. Device check: enhanced toggle
   attaches SUI watchdog; reconnect test is best-effort (restarting system-side
   SUI bridge may not be practical); report if not actually exercised.

## Task 2 — bound SUI process output and timeout

File: `SuiPrivilegedBackend.kt`.

1. Keep `COMMAND_TIMEOUT_MS = 15_000L`; clarify scope: covers wait for process
   completion after process creation, not a hung Binder call in `newProcess`.
2. After `newProcess`, start two daemon reader threads, one for
   `inputStream`, one for `errorStream`; each drains to its own bounded
   `AtomicReference<String>` (cap each at e.g. 64 KiB, then continue draining
   without retaining further bytes). Do not read stdout before stderr or vice
   versa.
3. `waitForTimeout(COMMAND_TIMEOUT_MS, MILLISECONDS)`. On timeout, call
   `destroy()`, close both streams, join each reader up to 500ms, return
   `ExecResult(false, Sui, -1, combinedOutput)` and log `sui_shell_timeout` with
   no command contents. On normal exit, close streams and join readers up to
   1s; combine stdout and stderr for diagnostics.
4. Catch/interruption: rethrow `CancellationException`; on
   `InterruptedException`, restore thread interrupt and return failure; on other
   exceptions log `sui_shell_failed` and return `ExecResult(false, ...)`.
   `finally` closes process streams and destroys the remote process best-effort.
5. Tests/manual: run ordinary shell command returns exit/output; stderr-heavy
   command cannot deadlock; long sleep times out after ~15s; be explicit that
   Binder-side process creation itself is not hard bounded. If no debug-only
   test hook exists, mark the device timeout path unverified rather than
   executing an invasive device command.

## Task 3 — user-service lock, timeout, stale recovery guard, keep rule

Files: `PrivilegedKeepAliveUserService.kt`, `app/proguard-rules.pro`.

1. `execute(vararg command)` uses a `ProcessBuilder` reader daemon thread (the
   local command merges stderr already), closes stdin, waits at most 10s, then
   `destroyForcibly()` on timeout; close stream and join reader up to 500ms.
   Return `-1 to capturedOutput` on timeout. On interruption, re-interrupt and
   return failure; caller must stop immediately on `exit < 0`/interrupted.
2. Remove `@Synchronized` from `recover`. Under `synchronized(this)`, verify
   same `clients[uid]?.binder === client` and apply the existing 30s
   crash-loop test. Do **not** move `lastRecovery[uid]` earlier than the
   existing point: set it immediately before a recovery broadcast, after
   package-state query confirms `stopped=false`.
3. Run `dumpsys package` outside lock. Before the recovery `am broadcast`, take
   lock and verify same binder still registered; if replaced/unwatched, return
   without broadcasting. After process result, recheck same binder before
   recording `reports`. This prevents stale recovery after a reconnect and keeps
   reports/watch state lock-consistent.
4. `report` synchronizes on `this` (or every caller synchronizes; choose one
   consistent convention). Keep `watch/unwatch/close/isIdle` synchronized.
   `onEmpty()` must be called outside the monitor if it can synchronously stop
   the service; ensure no external command is executed under lock.
5. Add exact ProGuard rule:
   ```
   -keep class com.brycewg.asrkb.ui.floating.PrivilegedKeepAliveUserService { public <init>(); *; }
   ```
   Class renaming alone is not considered a defect: runtime `ComponentName` is
   constructed from the class literal. Verify release mapping and dex contain
   a public no-arg constructor callable by Shizuku/SUI’s reflective starter.
6. Tests: pure helper for “same client/generation remains owner before
   broadcast”; release mapping/dex inspection. Android service lifecycle remains
   manual/device verification.

## Task 4 — FGS independent start, fallback, bounded self-heal

Files: `KeepAliveCoordinator.kt`, `FloatingKeepAliveService.kt`.

1. `KeepAliveCoordinator.startForeground`:
   - If privileged `runShell` returns `ok=true`, log it and return.
   - If it returns null or `ok=false`, log failure and call
     `startForegroundNormally`; do not treat a non-null failed result as final.
   - Keep `tryAcquireStartWindow` and one `start_result` event.
2. Avoid the 3.5s cooldown double-start: in each `reconcile` or
   `runScheduledCheck`, compute a single `fgsStartResult` at most once and reuse
   the result for diagnostics. When `reconcile` first calls
   `startForeground(context, "reconcile")`, watchdog-ready code must not call
   it again for the same pass. Add a parameter/flag such as `fgsAlreadyEnsured`
   to the watchdog attach path or remove its duplicate call when the current
   pass already started it. `runScheduledCheck` similarly performs only one
   call and still logs `job_result`; do not let the cooldown silently suppress
   the job result.
3. `reconcile` must start/ensure normal FGS independently of watchdog binding:
   when `floatingKeepAliveEnabled`, attempt once before entering/awaiting
   watchdog bind. Keep enhanced-only behavior: if normal keep-alive pref false,
   do not start this FGS.
4. Stale root journal:
   - On switching to SUI, try root cleanup without holding the coordinator
     mutex longer than the existing command timeout.
   - If cleanup returns false **or throws/timeouts**, log
     `root_watchdog_cleanup_stale`, clear only stale `root_started` journal key,
     then continue SUI. Document residual: an orphaned root daemon may still
     issue one recovery if root cleanup was unavailable, but it cannot block SUI.
   - Do not clear journal for a normal user disable unless cleanup semantics
     are intentionally changed.
5. `FloatingKeepAliveService` self-heal must be bounded and suppression-aware:
   - fields: `userStopped`, `restartScheduled`, `startRejected`, restart attempt
     count/window, lifecycle generation (or equivalent cancellation token).
   - On ACTION_STOP: mark `userStopped=true`, increment generation, cancel any
     posted restart callback; do not restart.
   - On accepted ACTION_START/sticky rebuild: clear `userStopped`, clear
     `startRejected`, reset restart backoff after a stable running interval.
   - If `startForegroundWithNotification` catches a system restriction (existing
     `service_start_rejected` path), set `startRejected=true`; do not schedule
     a retry from this rejection. This prevents an infinite 2s rejected-FGS loop.
   - On timeout or unexpected destroy only, if pref remains enabled, not
     user-stopped, and not startRejected, schedule a bounded backoff sequence
     (2s, 10s, 60s; maximum 3 attempts per 10 minutes). Delayed callback must
     check generation, `userStopped`, `startRejected`, and pref again before
     calling `start(app)`; catch/log failure. Reset attempts only after service
     has remained foreground for a stable interval (e.g. 2 minutes).
   - Keep START_STICKY/current idempotent path. The 60s/max-attempt policy avoids
     loops under persistent Android 12+ background-start restrictions.
6. Tests/manual: shell failure falls back; each pass does one start attempt;
   enhanced-only does not start ordinary FGS; ACTION_STOP cancels pending retry;
   `service_start_rejected` does not restart; timeout/unexpected destroy retries
   within cap; FGS remains `specialUse`, microphone FGS behavior unchanged.

## Task 5 — release verification

1. Bump `versionName` to `4.7.1-sui.3`, keep `versionCode=183`; update
   `CHANGELOG.md` and `CHANGELOG_EN.md`.
2. Run:
   ```
   gradle :app:compileDebugKotlin :app:ktlintMainSourceSetCheck :app:testDebugUnitTest
   gradle :app:assembleRelease
   ```
   with JDK 21, Android SDK, and `-I D:\Project\_research\gradle-aliyun.init.gradle`.
   Inspect release mapping/dex for public user-service no-arg constructor;
   inspect manifest for unchanged `microphone`/`specialUse` FGS types; verify
   APK signature and SHA-256.
3. Copy APK to
   `D:\Project\dist\BiBi-Keyboard-4.7.1-sui.3-test-arm64-v8a.apk`; PR to `main`,
   merge, create `v4.7.1-sui.3` release with asset; update `dist/README.txt`.
4. Device testing is manual; do not adb install without explicit consent. Report
   only actually observed SUI/FGS/recognition outcomes.

## Review residuals

- Shizuku callbacks execute on main by default; all work is dispatched to IO.
  Shizuku received listener is self-triggered by SUI `Sui.init`, not treated as
  proof the SUI server reappeared. Bounded retries after dead only claim
  best-effort reconnection, not guaranteed recovery if the system bridge is
  unavailable beyond 15s.
- SUI `newProcess` and some Shizuku Binder methods are synchronous; output
  readers and process wait are bounded, but process creation Binder call cannot
  be preempted by a coroutine timeout.
- FGS start rejection is sticky-suppressed and bounded; a user foregrounding
  BiBi/opening settings can call normal start again. No infinite retry.
- Real-device SUI service restart/reconnect may not be practical to exercise
  without root/system intervention; report that path as unverified if not
  actually tested.
