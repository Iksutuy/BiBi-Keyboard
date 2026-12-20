/** SUI（Shizuku API）特权后端：识别并复用 SUI 的 shell/root 能力，归属 ui/floating。 */
package com.brycewg.asrkb.ui.floating

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.brycewg.asrkb.store.debug.DebugLogManager
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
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

    @Volatile
    private var initialized = false

    @Volatile
    private var suiAvailable = false

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
        if (initialized) return
        initialized = true
        val ok = runCatching { Sui.init(context.packageName) }.getOrDefault(false)
        suiAvailable = ok && runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        runCatching {
            DebugLogManager.logBase(
                context,
                "keepalive",
                "sui_init",
                data = mapOf("available" to suiAvailable)
            )
        }
    }

    fun isAvailable(): Boolean {
        if (!initialized) return false
        return runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    }

    fun isGranted(): Boolean {
        if (!isAvailable()) return false
        return runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    /**
     * Requests the Shizuku/SUI permission. SUI shows its own grant UI (or returns immediately
     * when the user already granted shell permission to this package).
     */
    suspend fun requestPermission(context: Context): Boolean {
        if (!isAvailable()) return false
        if (isGranted()) return true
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
        if (!isGranted()) return@withContext null
        var process: ShizukuRemoteProcess? = null
        try {
            val p = newProcess(arrayOf("sh", "-c", command))
            process = p
            val output = p.inputStream.bufferedReader().use { it.readText() }.trim()
            val finished = withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
                p.waitForTimeout(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } ?: false
            val exit = if (finished) {
                runCatching { p.exitValue() }.getOrDefault(-1)
            } else {
                p.destroy()
                -1
            }
            PrivilegedAccessManager.ExecResult(exit == 0, PrivilegedAccessManager.PrivilegedMethod.Sui, exit, output)
        } catch (t: Throwable) {
            logWarning(
                context,
                "sui_shell_failed",
                mapOf("error" to t.javaClass.simpleName, "message" to (t.message ?: ""))
            )
            PrivilegedAccessManager.ExecResult(false, PrivilegedAccessManager.PrivilegedMethod.Sui)
        } finally {
            runCatching { process?.destroy() }
        }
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
