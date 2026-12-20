/** SUI（Shizuku API）特权后端：识别并复用 SUI 的 shell/root 能力，归属 ui/floating。 */
package com.brycewg.asrkb.ui.floating

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import rikka.sui.Sui

/**
 * SUI is a Magisk module that implements the Shizuku API without a manager app.
 *
 * Porter's Shizuku backend expects a manager package declaring Shizuku's permission and a
 * ContentProvider delivery, so SUI is invisible to it: Porter.availability() returns
 * NotInstalled, root is not in PATH, and the keep-alive toggle reports
 * "Porter / Shizuku unavailable and root not detected".
 *
 * SUI's binder is instead obtained through rikka.sui.Sui.init(packageName), which feeds the
 * Shizuku API directly. This backend exposes the same operations the keep-alive code needs
 * (permission, shell commands, user service watchdog) on that binder.
 */
internal object SuiPrivilegedBackend {
    private const val TAG = "SuiPrivilegedBackend"
    private const val PERMISSION_REQUEST_CODE = 0x5355
    private const val PERMISSION_TIMEOUT_MS = 30_000L
    private const val COMMAND_TIMEOUT_MS = 15_000L
    private const val MAX_RETAINED_OUTPUT_BYTES = 64 * 1024
    private const val STREAM_READ_BUFFER_BYTES = 8 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initLock = Any()
    private val listenersRegistered = AtomicBoolean(false)

    @Volatile
    private var initialized = false

    @Volatile
    private var suiInited = false

    @Volatile
    private var appContext: Context? = null

    private var retryJob: Job? = null

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        scope.launch {
            val (context, wasAvailable) = synchronized(initLock) {
                val previouslyAvailable = initialized && suiInited
                initialized = false
                suiInited = false
                appContext to previouslyAvailable
            }
            context?.let {
                logInit(context, available = false, retry = true)
                logWarning(context, "sui_binder_dead", emptyMap())
                if (wasAvailable) KeepAliveCoordinator.refreshRuntime(context)
                scheduleRetries(context)
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        appContext?.let { app ->
            scope.launch {
                val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
                if (SuiInitState.shouldInitializeAfterBinderReceived(binderAlive)) {
                    ensureInitialized(app, notify = true)
                }
            }
        }
    }

    fun init(context: Context) {
        val app = context.applicationContext
        synchronized(initLock) { appContext = app }
        if (listenersRegistered.compareAndSet(false, true)) {
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addBinderReceivedListener(binderReceivedListener)
        }
        scope.launch { ensureInitialized(app, notify = true) }
    }

    suspend fun ensureInitialized(context: Context, notify: Boolean = false): Boolean = ensureInitializedInternal(
        context,
        notify,
        retryOwner = null
    )

    private suspend fun ensureInitializedInternal(
        context: Context,
        notify: Boolean,
        retryOwner: Job?
    ): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        var initAttempted = false
        var available = false
        var becameAvailable = false
        var lostAvailability = false
        synchronized(initLock) {
            appContext = app
            val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            val wasAvailable = initialized && suiInited
            val currentState = SuiInitState(initialized, suiInited).afterPing(binderAlive)
            initialized = currentState.initialized
            suiInited = currentState.suiInited
            if (!initialized || !suiInited || !binderAlive) {
                initAttempted = true
                val initOk = runCatching { Sui.init(app.packageName) }.getOrDefault(false)
                val pingAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
                val state = SuiInitState.afterInit(initOk, pingAlive)
                suiInited = state.suiInited
                initialized = state.initialized
            }
            available = initialized && suiInited
            becameAvailable = !wasAvailable && available
            lostAvailability = wasAvailable && !available
            if (available) {
                if (retryJob !== retryOwner) {
                    retryJob?.cancel()
                    retryJob = null
                }
            }
        }
        if (initAttempted || becameAvailable || lostAvailability) logInit(app, available, retry = !available)
        if (becameAvailable && notify) KeepAliveCoordinator.refreshRuntime(app)
        if (lostAvailability) KeepAliveCoordinator.refreshRuntime(app)
        available
    }

    private fun scheduleRetries(context: Context) {
        synchronized(initLock) {
            retryJob?.cancel()
            retryJob = scope.launch {
                val owner = currentCoroutineContext().job
                try {
                    // Attempts occur at 2s, 5s, and 15s after binder death.
                    for (waitMs in listOf(2_000L, 3_000L, 10_000L)) {
                        delay(waitMs)
                        if (ensureInitializedInternal(context, notify = true, retryOwner = owner)) return@launch
                    }
                } finally {
                    synchronized(initLock) {
                        if (retryJob === owner) retryJob = null
                    }
                }
            }
        }
    }

    private fun logInit(context: Context, available: Boolean, retry: Boolean) {
        runCatching {
            DebugLogManager.logBase(
                context,
                "keepalive",
                "sui_init",
                data = mapOf("available" to available, "retry" to retry)
            )
        }
    }

    fun isAvailable(): Boolean {
        var lostContext: Context? = null
        val available = synchronized(initLock) {
            val wasAvailable = initialized && suiInited
            val pingAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            val state = SuiInitState(initialized, suiInited).afterPing(pingAlive)
            initialized = state.initialized
            suiInited = state.suiInited
            if (wasAvailable && !state.isAvailable) lostContext = appContext
            state.isAvailable
        }
        lostContext?.let {
            logInit(it, available = false, retry = true)
            KeepAliveCoordinator.refreshRuntime(it)
        }
        return available
    }

    fun isGranted(): Boolean {
        var lostContext: Context? = null
        val granted = synchronized(initLock) {
            val wasAvailable = initialized && suiInited
            val state = SuiInitState(initialized, suiInited)
                .afterPing(runCatching { Shizuku.pingBinder() }.getOrDefault(false))
            initialized = state.initialized
            suiInited = state.suiInited
            if (wasAvailable && !state.isAvailable) lostContext = appContext
            if (!state.isAvailable) {
                false
            } else {
                runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
                    .getOrDefault(false)
            }
        }
        lostContext?.let {
            logInit(it, available = false, retry = true)
            KeepAliveCoordinator.refreshRuntime(it)
        }
        return granted
    }

    /**
     * Requests the Shizuku/SUI permission. SUI shows its own grant UI (or returns immediately
     * when the user already granted shell permission to this package).
     */
    suspend fun requestPermission(context: Context): Boolean {
        if (!ensureInitialized(context)) return false
        if (withContext(Dispatchers.IO) { isGranted() }) return true
        val result = CompletableDeferred<Boolean>()
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == PERMISSION_REQUEST_CODE) {
                result.complete(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        return try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            withTimeoutOrNull(PERMISSION_TIMEOUT_MS) { result.await() } ?: false
        } catch (t: Throwable) {
            logWarning(context, "sui_permission_failed", mapOf("error" to t.javaClass.simpleName))
            false
        } finally {
            runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
        }
    }

    /**
     * Runs `sh -c <command>` through the Shizuku/SUI server and returns its exit code/output.
     * Returns null when SUI is not granted so callers can fall through to root.
     */
    suspend fun runShell(
        context: Context,
        command: String
    ): PrivilegedAccessManager.ExecResult? = withContext(Dispatchers.IO) {
        if (!ensureInitialized(context) || !isGranted()) return@withContext null
        var process: ShizukuRemoteProcess? = null
        var stdout: InputStream? = null
        var stderr: InputStream? = null
        var stdin: OutputStream? = null
        val stdoutCapture = BoundedOutputCapture()
        val stderrCapture = BoundedOutputCapture()
        val readers = mutableListOf<Thread>()
        try {
            // newProcess() is a synchronous Binder call. COMMAND_TIMEOUT_MS starts only after
            // this call returns, so it does not claim to preempt a blocked process creation.
            val p = newProcess(arrayOf("sh", "-c", command))
            process = p
            stdout = p.inputStream
            stderr = p.errorStream
            stdin = p.outputStream
            readers += startStreamReader("sui-shell-stdout", stdout!!, stdoutCapture)
            readers += startStreamReader("sui-shell-stderr", stderr!!, stderrCapture)

            val finished = p.waitForTimeout(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                cleanupProcess(p, stdout, stderr, stdin, readers, 500L)
                logWarning(context, "sui_shell_timeout", mapOf("timeoutMs" to COMMAND_TIMEOUT_MS))
                return@withContext PrivilegedAccessManager.ExecResult(
                    false,
                    PrivilegedAccessManager.PrivilegedMethod.Sui,
                    -1,
                    combineOutput(stdoutCapture.text(), stderrCapture.text())
                )
            }

            val exit = runCatching { p.exitValue() }.getOrDefault(-1)
            // Close first so readers cannot append after the bounded join and output snapshot.
            val interruptedDuringCleanup = cleanupProcess(p, stdout, stderr, stdin, readers, 1_000L)
            if (interruptedDuringCleanup) {
                logWarning(context, "sui_shell_failed", mapOf("error" to InterruptedException::class.java.simpleName))
                return@withContext PrivilegedAccessManager.ExecResult(
                    false,
                    PrivilegedAccessManager.PrivilegedMethod.Sui,
                    -1,
                    combineOutput(stdoutCapture.text(), stderrCapture.text())
                )
            }
            PrivilegedAccessManager.ExecResult(
                exit == 0,
                PrivilegedAccessManager.PrivilegedMethod.Sui,
                exit,
                combineOutput(stdoutCapture.text(), stderrCapture.text())
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: InterruptedException) {
            cleanupProcess(process, stdout, stderr, stdin, readers, 500L)
            Thread.currentThread().interrupt()
            logWarning(context, "sui_shell_failed", mapOf("error" to e.javaClass.simpleName))
            PrivilegedAccessManager.ExecResult(
                false,
                PrivilegedAccessManager.PrivilegedMethod.Sui,
                -1,
                combineOutput(stdoutCapture.text(), stderrCapture.text())
            )
        } catch (t: Throwable) {
            logWarning(
                context,
                "sui_shell_failed",
                mapOf("error" to t.javaClass.simpleName)
            )
            cleanupProcess(process, stdout, stderr, stdin, readers, 500L)
            PrivilegedAccessManager.ExecResult(
                false,
                PrivilegedAccessManager.PrivilegedMethod.Sui,
                -1,
                combineOutput(stdoutCapture.text(), stderrCapture.text())
            )
        } finally {
            closeProcessStreams(stdout, stderr, stdin)
            bestEffort { process?.destroy() }
        }
    }

    /** Destroy and close the remote process before waiting for readers and taking their snapshot. */
    private fun cleanupProcess(
        process: ShizukuRemoteProcess?,
        stdout: InputStream?,
        stderr: InputStream?,
        stdin: OutputStream?,
        readers: List<Thread>,
        joinTimeoutMs: Long
    ): Boolean {
        bestEffort { process?.destroy() }
        closeProcessStreams(stdout, stderr, stdin)
        return joinReaders(readers, joinTimeoutMs)
    }

    private fun startStreamReader(
        name: String,
        stream: InputStream,
        capture: BoundedOutputCapture
    ): Thread = Thread {
        val buffer = ByteArray(STREAM_READ_BUFFER_BYTES)
        try {
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                if (count > 0) capture.append(buffer, count)
            }
        } catch (_: Throwable) {
            // Closing a remote stream during timeout/cancellation commonly interrupts read().
            // The process result and primary shell failure log carry the actionable status.
        }
    }.apply {
        this.name = name
        isDaemon = true
        start()
    }

    private fun joinReaders(readers: List<Thread>, timeoutMs: Long): Boolean {
        var interrupted = false
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        for (reader in readers) {
            val remainingNanos = deadlineNanos - System.nanoTime()
            if (remainingNanos <= 0L) break
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(remainingNanos)
            val remainingSubMillis = (remainingNanos % TimeUnit.MILLISECONDS.toNanos(1))
                .toInt()
                .coerceAtLeast(1)
            try {
                reader.join(remainingMs, remainingSubMillis)
            } catch (_: InterruptedException) {
                interrupted = true
                Thread.interrupted()
            }
        }
        if (interrupted) Thread.currentThread().interrupt()
        return interrupted
    }

    private fun closeProcessStreams(input: InputStream?, error: InputStream?, output: OutputStream?) {
        bestEffort { input?.close() }
        bestEffort { error?.close() }
        bestEffort { output?.close() }
    }

    private inline fun bestEffort(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Remote process cleanup is best effort; the original result/error is authoritative.
        }
    }

    private fun combineOutput(stdout: String, stderr: String): String = buildString {
        append(stdout)
        if (stdout.isNotEmpty() && stderr.isNotEmpty()) append('\n')
        append(stderr)
    }.trim()

    private class BoundedOutputCapture {
        private val retainedBytes = ByteArrayOutputStream(MAX_RETAINED_OUTPUT_BYTES)
        private val retained = AtomicReference("")

        @Synchronized
        fun append(buffer: ByteArray, count: Int) {
            val remaining = MAX_RETAINED_OUTPUT_BYTES - retainedBytes.size()
            if (remaining <= 0) return
            retainedBytes.write(buffer, 0, count.coerceAtMost(remaining))
            retained.set(String(retainedBytes.toByteArray(), Charsets.UTF_8))
        }

        fun text(): String = retained.get()
    }

    fun userServiceArgs(context: Context): Shizuku.UserServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context, PrivilegedKeepAliveUserService::class.java)
    )
        .processNameSuffix("keepalive")
        .tag("bibi_keepalive")
        .version(2)
        .daemon(true)

    /**
     * Binds the privileged keep-alive watchdog as a Shizuku/SUI user service. The returned
     * flow emits the watchdog binder and closes when the service disconnects.
     */
    fun userService(context: Context): Flow<IBinder> = callbackFlow {
        val args = userServiceArgs(context)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service != null) {
                    trySend(service)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                close()
            }
        }
        withContext(Dispatchers.Main.immediate) {
            Shizuku.bindUserService(args, connection)
        }
        awaitClose {
            runCatching {
                Shizuku.unbindUserService(args, connection, false)
            }
        }
    }

    /** Removes the SUI/Shizuku user service (used when enhanced keep-alive is turned off). */
    fun stopUserService(context: Context) {
        if (!isAvailable()) return
        runCatching {
            Shizuku.unbindUserService(userServiceArgs(context), null, true)
        }.onFailure {
            logWarning(context, "sui_stop_user_service_failed", mapOf("error" to it.javaClass.simpleName))
        }
    }

    /**
     * Shizuku API 13.x keeps newProcess() private; reflection is stable here because the
     * library class is packaged in the app and is kept by proguard-rules.pro.
     */
    @Suppress("UNCHECKED_CAST")
    private fun newProcess(cmd: Array<String>): ShizukuRemoteProcess {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java
        )
        method.isAccessible = true
        return method.invoke(null, cmd, null, null) as ShizukuRemoteProcess
    }

    private fun logWarning(context: Context, event: String, data: Map<String, Any?>) {
        runCatching {
            DebugLogManager.logWarning(context, "keepalive", event, data = data)
        }
    }
}
