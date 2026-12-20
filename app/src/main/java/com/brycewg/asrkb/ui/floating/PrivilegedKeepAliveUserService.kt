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

    private class Client(val binder: IBinder, val death: IBinder.DeathRecipient)
    private val clients = mutableMapOf<Int, Client>()
    private val reports = mutableMapOf<Int, Bundle>()
    private val lastRecovery = mutableMapOf<Int, Long>()
    private val worker = Executors.newSingleThreadScheduledExecutor()

    @Synchronized
    override fun watch(client: IBinder, packageName: String, token: String): Bundle {
        val uid = Binder.getCallingUid()
        clients.remove(uid)?.let { it.binder.unlinkToDeath(it.death, 0) }
        val death = IBinder.DeathRecipient {
            // 留出 force-stop 状态写入和正常重建的时间；重连会替换客户端，取消旧恢复。
            worker.schedule({ recover(uid, client, packageName, token) }, 1, TimeUnit.SECONDS)
        }
        client.linkToDeath(death, 0)
        clients[uid] = Client(client, death)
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

    private fun recover(uid: Int, client: IBinder, packageName: String, token: String) {
        val now = SystemClock.elapsedRealtime()
        // 应用启动即崩溃时，不让独立守护把崩溃变成无限拉起。
        val mayRecover = synchronized(this) {
            if (clients[uid]?.binder !== client) return
            val previous = lastRecovery[uid]
            previous == null || now - previous >= 30_000L
        }
        if (!mayRecover) {
            report(uid, client, "crash_loop_suppressed")
            return
        }
        val userId = uid / 100000
        try {
            val (queryExit, packageState) = execute("dumpsys", "package", packageName)
            if (queryExit < 0) return
            val userLine = packageState.lineSequence().firstOrNull { it.trimStart().startsWith("User $userId:") }
            if (queryExit != 0 || userLine == null) {
                report(uid, client, "package_state_unavailable", queryExit)
                return
            }
            if (!userLine.contains("stopped=false")) {
                report(uid, client, "package_stopped")
                return
            }
            // Re-check ownership after the query; never broadcast for a replaced client.
            val stillOwner = synchronized(this) {
                if (clients[uid]?.binder !== client) {
                    false
                } else {
                    lastRecovery[uid] = SystemClock.elapsedRealtime()
                    true
                }
            }
            if (!stillOwner) return
            val (exit, _) = execute(
                "am", "broadcast", "--user", userId.toString(),
                "-n", "$packageName/${BootReceiver::class.java.name}",
                "-a", BootReceiver.ACTION_RESTORE,
                "--es", FloatingKeepAliveService.EXTRA_CALLER_TOKEN, token
            )
            if (exit < 0) return
            report(uid, client, "recovery_attempt", exit)
        } catch (e: IOException) {
            report(uid, client, "command_io_error")
        }
    }

    @Synchronized
    private fun report(uid: Int, client: IBinder, event: String, exit: Int? = null) {
        if (clients[uid]?.binder !== client) return
        reports[uid] = Bundle().apply {
            putString("event", event)
            if (exit != null) putInt("exit", exit)
        }
    }

    private fun execute(vararg command: String): Pair<Int, String> {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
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
