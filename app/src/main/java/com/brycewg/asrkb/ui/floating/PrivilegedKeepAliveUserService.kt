/** 独立特权进程的 Binder 看门狗；Porter/Shizuku 与 Root 共用，归属 ui/floating。 */
package com.brycewg.asrkb.ui.floating

import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import com.brycewg.asrkb.BootReceiver
import com.brycewg.asrkb.aidl.IKeepAliveWatchdog
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

class PrivilegedKeepAliveUserService private constructor(private val onEmpty: () -> Unit) : IKeepAliveWatchdog.Stub() {
    constructor() : this({})

    companion object {
        internal fun forRoot(onEmpty: () -> Unit): PrivilegedKeepAliveUserService = PrivilegedKeepAliveUserService(onEmpty)
    }

    private class Client(val binder: IBinder, val generation: Any, val death: IBinder.DeathRecipient)
    private val clients = mutableMapOf<Int, Client>()
    private val reports = mutableMapOf<Int, Bundle>()
    private val lastRecovery = mutableMapOf<Int, Long>()
    private val ownerGuardedStart = OwnerGuardedStart(this)
    private val worker = Executors.newSingleThreadScheduledExecutor()

    @Synchronized
    override fun watch(client: IBinder, packageName: String, token: String): Bundle {
        val uid = Binder.getCallingUid()
        clients.remove(uid)?.let { it.binder.unlinkToDeath(it.death, 0) }
        val generation = Any()
        val death = IBinder.DeathRecipient {
            // 留出 force-stop 状态写入和正常重建的时间；重连会替换客户端，取消旧恢复。
            worker.schedule({ recover(uid, client, generation, packageName, token) }, 1, TimeUnit.SECONDS)
        }
        client.linkToDeath(death, 0)
        clients[uid] = Client(client, generation, death)
        return reports.remove(uid) ?: Bundle()
    }

    override fun unwatch(client: IBinder?) {
        val uid = Binder.getCallingUid()
        val shouldStop = synchronized(this) {
            // 迟到的解绑只能撤销自己这一代绑定；null 用于新进程清理上次留下的守护。
            if (client != null && clients[uid]?.binder !== client) {
                clients.isEmpty()
            } else {
                clients.remove(uid)?.let { it.binder.unlinkToDeath(it.death, 0) }
                reports.remove(uid)
                lastRecovery.remove(uid)
                clients.isEmpty()
            }
        }
        if (shouldStop) onEmpty()
    }

    override fun destroy() {
        check(Binder.getCallingUid() == Process.myUid() || Binder.getCallingUid() == 0 || Binder.getCallingUid() == 2000)
        close()
        exitProcess(0)
    }

    @Synchronized
    internal fun isIdle(): Boolean = clients.isEmpty()

    @Synchronized
    internal fun close() {
        clients.values.forEach { it.binder.unlinkToDeath(it.death, 0) }
        clients.clear()
        worker.shutdownNow()
    }

    private fun recover(uid: Int, client: IBinder, generation: Any, packageName: String, token: String) {
        val now = SystemClock.elapsedRealtime()
        // 应用启动即崩溃时，不让独立守护把崩溃变成无限拉起。
        val mayRecover = synchronized(this) {
            if (!isCurrentClient(uid, client, generation)) return
            val previous = lastRecovery[uid]
            previous == null || now - previous >= 30_000L
        }
        if (!mayRecover) {
            report(uid, client, generation, "crash_loop_suppressed")
            return
        }
        val userId = uid / 100000
        try {
            val (queryExit, packageState) = execute("dumpsys", "package", packageName)
            if (queryExit < 0) return
            val userLine = packageState.lineSequence().firstOrNull { it.trimStart().startsWith("User $userId:") }
            if (queryExit != 0 || userLine == null) {
                report(uid, client, generation, "package_state_unavailable", queryExit)
                return
            }
            if (!userLine.contains("stopped=false")) {
                report(uid, client, generation, "package_stopped")
                return
            }
            // Check and start under the owner lock; process wait/output stays outside it.
            val broadcastResult = executeForOwner(
                uid,
                client,
                generation,
                "am", "broadcast", "--user", userId.toString(),
                "-n", "$packageName/${BootReceiver::class.java.name}",
                "-a", BootReceiver.ACTION_RESTORE,
                "--es", FloatingKeepAliveService.EXTRA_CALLER_TOKEN, token
            ) ?: return
            val (exit, _) = broadcastResult
            if (exit < 0) return
            report(uid, client, generation, "recovery_attempt", exit)
        } catch (e: IOException) {
            report(uid, client, generation, "command_io_error")
        }
    }

    @Synchronized
    private fun report(uid: Int, client: IBinder, generation: Any, event: String, exit: Int? = null) {
        if (!isCurrentClient(uid, client, generation)) return
        reports[uid] = Bundle().apply {
            putString("event", event)
            if (exit != null) putInt("exit", exit)
        }
    }

    private fun execute(vararg command: String): Pair<Int, String> {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        return execute(process)
    }

    private fun executeForOwner(uid: Int, client: IBinder, generation: Any, vararg command: String): Pair<Int, String>? {
        val process = ownerGuardedStart.startIfOwner(
            isOwner = { isCurrentClient(uid, client, generation) },
            start = {
                lastRecovery[uid] = SystemClock.elapsedRealtime()
                ProcessBuilder(*command).redirectErrorStream(true).start()
            }
        ) ?: return null
        return execute(process)
    }

    private fun isCurrentClient(uid: Int, binder: IBinder, generation: Any): Boolean =
        clients[uid]?.let { it.binder === binder && it.generation === generation } == true

    private fun execute(process: java.lang.Process): Pair<Int, String> {
        val output = StringBuilder()
        val outputLock = Any()
        val reader = Thread({
            try {
                process.inputStream.bufferedReader().use { stream ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        synchronized(outputLock) { output.append(buffer, 0, count) }
                    }
                }
            } catch (_: IOException) {
                // The process may be forcibly stopped on timeout or interruption.
            }
        }, "keepalive-command-reader").apply {
            isDaemon = true
            start()
        }

        fun capturedOutput(): String = synchronized(outputLock) { output.toString() }
        fun closeQuietly(closeable: java.io.Closeable) {
            try {
                closeable.close()
            } catch (_: IOException) {
                // Best-effort process cleanup.
            }
        }

        return try {
            process.outputStream.close()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                closeQuietly(process.inputStream)
                reader.join(500)
                -1 to capturedOutput()
            } else {
                reader.join(500)
                process.exitValue() to capturedOutput()
            }
        } catch (e: InterruptedException) {
            process.destroyForcibly()
            closeQuietly(process.inputStream)
            try {
                reader.join(500)
            } catch (_: InterruptedException) {
                // Preserve the original interruption while keeping cleanup bounded.
            }
            Thread.currentThread().interrupt()
            -1 to capturedOutput()
        } finally {
            closeQuietly(process.outputStream)
            closeQuietly(process.inputStream)
            closeQuietly(process.errorStream)
            process.destroy()
        }
    }
}

/** Serializes the final owner check with process creation, not process execution/wait. */
internal class OwnerGuardedStart(private val lock: Any) {
    fun <T> startIfOwner(isOwner: () -> Boolean, start: () -> T): T? = synchronized(lock) {
        if (isOwner()) start() else null
    }
}
