/**
 * 悬浮球前台保活服务：通过常驻通知维持进程优先级。
 *
 * 归属模块：ui/floating
 */
package com.brycewg.asrkb.ui.floating

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.R
import com.brycewg.asrkb.asr.provider.ProviderId
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.AsrVendorUi
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.ArrayDeque
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class FloatingKeepAliveService : Service() {

    @Volatile
    private var keepAliveStarted = false
    private val notificationStateLock = Any()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var notificationRefreshJob: Job? = null
    private var stableForegroundJob: Job? = null
    private var suppressDestroyRestart = false

    companion object {
        private const val TAG = "FloatingKeepAliveSvc"
        private const val CHANNEL_ID = "floating_keep_alive"
        private const val NOTIFICATION_ID = 4101
        private const val NOTIFICATION_REFRESH_INTERVAL_MS = 60_000L
        private const val STABLE_FOREGROUND_INTERVAL_MS = 2 * 60_000L
        private const val RESTART_WINDOW_MS = 10 * 60_000L
        private const val MAX_RESTART_ATTEMPTS = 3
        private const val TOKEN_PREFS = "floating_keep_alive_auth"
        private const val TOKEN_KEY = "caller_token"
        private val RESTART_BACKOFF_MS = longArrayOf(2_000L, 10_000L, 60_000L)
        private val restartLock = Any()
        private val restartAttempts = ArrayDeque<Long>()
        private val restartScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var lifecycleGeneration = 0L
        private var userStopped = false
        private var restartScheduled = false
        private var startRejected = false
        private var restartJob: Job? = null
        const val EXTRA_CALLER_TOKEN = "com.brycewg.asrkb.extra.FLOATING_KEEP_ALIVE_TOKEN"

        const val ACTION_START = "com.brycewg.asrkb.action.FLOATING_KEEP_ALIVE_START"
        const val ACTION_STOP = "com.brycewg.asrkb.action.FLOATING_KEEP_ALIVE_STOP"

        @Synchronized
        internal fun getOrCreateCallerToken(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(
                TOKEN_PREFS,
                Context.MODE_PRIVATE
            )
            val existing = prefs.getString(TOKEN_KEY, null)
            if (!existing.isNullOrBlank()) return existing
            val generated = UUID.randomUUID().toString()
            prefs.edit().putString(TOKEN_KEY, generated).apply()
            return generated
        }

        fun start(context: Context) {
            val intent = Intent(context, FloatingKeepAliveService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CALLER_TOKEN, getOrCreateCallerToken(context))
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FloatingKeepAliveService::class.java).apply {
                action = ACTION_STOP
                putExtra(EXTRA_CALLER_TOKEN, getOrCreateCallerToken(context))
            }
            context.startService(intent)
        }
    }

    private lateinit var notificationManager: NotificationManager

    override fun attachBaseContext(newBase: Context?) {
        val wrapped = newBase?.let { LocaleHelper.wrap(it) }
        super.attachBaseContext(wrapped ?: newBase)
    }

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null && !isTrustedCaller(intent)) {
            Log.w(TAG, "Ignore unauthorized keep-alive request")
            DebugLogManager.logPersistent(
                this,
                "keepalive",
                "service_reject",
                mapOf(
                    "reason" to "token_mismatch"
                )
            )
            if (!keepAliveStarted) {
                markUserStopped()
                stopSelf()
            }
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_STOP -> {
                markUserStopped()
                DebugLogManager.logPersistent(this, "keepalive", "service_stop")
                keepAliveStarted = false
                stableForegroundJob?.cancel()
                stableForegroundJob = null
                stopNotificationRefreshLoop()
                clearNotificationSafely()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val rearmStableTimer = markStartAccepted()
                // 系统重启后可能以空 intent 触发重建：开关关闭时立即退出，避免误保活造成耗电。
                val prefs = try {
                    Prefs(this)
                } catch (_: Throwable) {
                    null
                }
                if (prefs != null && !prefs.floatingKeepAliveEnabled) {
                    DebugLogManager.logPersistent(
                        this,
                        "keepalive",
                        "service_skip",
                        mapOf(
                            "reason" to "pref_disabled"
                        )
                    )
                    keepAliveStarted = false
                    stableForegroundJob?.cancel()
                    stableForegroundJob = null
                    stopForegroundSafely()
                    stopSelf()
                    return START_NOT_STICKY
                }
                if (keepAliveStarted && intent?.action == ACTION_START) {
                    updateNotification()
                    startNotificationRefreshLoop()
                    if (rearmStableTimer) startStableForegroundTimer()
                    DebugLogManager.logPersistent(
                        this,
                        "keepalive",
                        "service_skip",
                        mapOf(
                            "reason" to "already_started",
                            "click_route" to notificationClickRouteId(prefs)
                        )
                    )
                    return START_STICKY
                }
                keepAliveStarted = true
                startForegroundWithNotification()
                DebugLogManager.logPersistent(
                    this,
                    "keepalive",
                    "service_start",
                    mapOf(
                        "action" to (intent?.action ?: "null"),
                        "click_route" to notificationClickRouteId(prefs)
                    )
                )
                return START_STICKY
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (keepAliveStarted) updateNotification()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground keep-alive timeout: startId=$startId, fgsType=$fgsType")
        DebugLogManager.logPersistent(
            this,
            "keepalive",
            "service_timeout",
            mapOf(
                "startId" to startId,
                "fgsType" to fgsType
            )
        )
        keepAliveStarted = false
        stableForegroundJob?.cancel()
        stableForegroundJob = null
        stopNotificationRefreshLoop()
        clearNotificationSafely()
        scheduleRestart("timeout")
        stopSelf(startId)
    }

    override fun onDestroy() {
        val wasUnexpected = !isUserStopped() && !suppressDestroyRestart
        keepAliveStarted = false
        stableForegroundJob?.cancel()
        stableForegroundJob = null
        stopNotificationRefreshLoop()
        serviceScope.cancel()
        clearNotificationSafely()
        super.onDestroy()
        if (wasUnexpected) scheduleRestart("destroy")
    }

    private fun isTrustedCaller(intent: Intent): Boolean {
        val expected = getOrCreateCallerToken(this)
        val provided = intent.getStringExtra(EXTRA_CALLER_TOKEN)
        return !provided.isNullOrBlank() && provided == expected
    }

    private fun notificationClickRouteId(prefs: Prefs?): String = try {
        KeepAliveNotificationClick.routeFromPrefs(prefs ?: Prefs(this)).id
    } catch (_: Throwable) {
        KeepAliveNotificationClick.defaultRoute.id
    }

    private fun startForegroundWithNotification() {
        try {
            val notification = buildKeepAliveNotification()
            synchronized(notificationStateLock) {
                if (!keepAliveStarted) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        } catch (t: RuntimeException) {
            if (isForegroundServiceStartRejected(t)) {
                markStartRejected()
                Log.w(TAG, "Foreground keep-alive start rejected by system", t)
                DebugLogManager.logPersistent(
                    this,
                    "keepalive",
                    "service_start_rejected",
                    mapOf(
                        "reason" to "foreground_service_restricted",
                        "msg" to t.message.safeLogSnippet()
                    )
                )
            } else {
                Log.e(TAG, "Foreground keep-alive start failed", t)
                suppressDestroyRestart = true
                DebugLogManager.logPersistent(
                    this,
                    "keepalive",
                    "service_start_failed",
                    mapOf("error" to t.javaClass.simpleName, "msg" to t.message.safeLogSnippet())
                )
            }
            keepAliveStarted = false
            stableForegroundJob?.cancel()
            stableForegroundJob = null
            stopNotificationRefreshLoop()
            stopSelf()
            if (!isForegroundServiceStartRejected(t)) scheduleRestart("start_failed")
            return
        }
        startNotificationRefreshLoop()
        startStableForegroundTimer()
    }

    private fun markStartAccepted(): Boolean {
        synchronized(restartLock) {
            val transition = StableForegroundTimerPolicy.afterAcceptedStart(
                currentGeneration = lifecycleGeneration,
                foregroundEstablished = keepAliveStarted
            )
            lifecycleGeneration = transition.generation
            userStopped = false
            startRejected = false
            restartScheduled = false
            restartJob?.cancel()
            restartJob = null
            return transition.rearmStableTimer
        }
    }

    private fun markUserStopped() {
        synchronized(restartLock) {
            lifecycleGeneration += 1
            userStopped = true
            restartScheduled = false
            restartJob?.cancel()
            restartJob = null
        }
    }

    private fun markStartRejected() {
        synchronized(restartLock) {
            lifecycleGeneration += 1
            startRejected = true
            restartScheduled = false
            restartJob?.cancel()
            restartJob = null
        }
    }

    private fun isUserStopped(): Boolean = synchronized(restartLock) { userStopped }

    private fun startStableForegroundTimer() {
        stableForegroundJob?.cancel()
        val generation = synchronized(restartLock) { lifecycleGeneration }
        stableForegroundJob = serviceScope.launch {
            delay(STABLE_FOREGROUND_INTERVAL_MS)
            synchronized(restartLock) {
                if (StableForegroundTimerPolicy.shouldResetAttempts(
                        timerGeneration = generation,
                        currentGeneration = lifecycleGeneration,
                        keepAliveStarted = keepAliveStarted,
                        userStopped = userStopped,
                        startRejected = startRejected
                    )
                ) {
                    restartAttempts.clear()
                }
            }
        }
    }

    private fun scheduleRestart(reason: String) {
        val context = applicationContext
        val scheduledGeneration: Long
        val delayMs: Long
        synchronized(restartLock) {
            if (userStopped || startRejected || restartScheduled || !isKeepAliveEnabled(context)) return
            val now = SystemClock.elapsedRealtime()
            while (restartAttempts.isNotEmpty() && now - restartAttempts.first() >= RESTART_WINDOW_MS) {
                restartAttempts.removeFirst()
            }
            if (restartAttempts.size >= MAX_RESTART_ATTEMPTS) {
                DebugLogManager.logPersistent(
                    context,
                    "keepalive",
                    "service_restart_suppressed",
                    mapOf("reason" to "attempt_limit", "trigger" to reason)
                )
                return
            }
            delayMs = RESTART_BACKOFF_MS[restartAttempts.size]
            restartScheduled = true
            scheduledGeneration = lifecycleGeneration
            restartJob = restartScope.launch {
                delay(delayMs)
                synchronized(restartLock) {
                    if (scheduledGeneration != lifecycleGeneration || userStopped || startRejected || !isKeepAliveEnabled(context)) {
                        if (scheduledGeneration == lifecycleGeneration) restartScheduled = false
                        return@synchronized
                    }
                    restartScheduled = false
                    val attemptTime = SystemClock.elapsedRealtime()
                    while (restartAttempts.isNotEmpty() && attemptTime - restartAttempts.first() >= RESTART_WINDOW_MS) {
                        restartAttempts.removeFirst()
                    }
                    if (restartAttempts.size >= MAX_RESTART_ATTEMPTS) {
                        DebugLogManager.logPersistent(
                            context,
                            "keepalive",
                            "service_restart_suppressed",
                            mapOf("reason" to "attempt_limit", "trigger" to reason)
                        )
                        return@synchronized
                    }
                    restartAttempts.addLast(attemptTime)
                    try {
                        DebugLogManager.logPersistent(
                            context,
                            "keepalive",
                            "service_restart_attempt",
                            mapOf("trigger" to reason, "delayMs" to delayMs)
                        )
                        start(context)
                    } catch (t: RuntimeException) {
                        Log.w(TAG, "Failed to schedule keep-alive restart", t)
                        DebugLogManager.logPersistent(
                            context,
                            "keepalive",
                            "service_restart_failed",
                            mapOf("trigger" to reason, "error" to t.javaClass.simpleName)
                        )
                        if (isForegroundServiceStartRejected(t)) {
                            markStartRejected()
                        } else {
                            scheduleRestart("start_call_failed")
                        }
                    }
                }
            }
        }
    }

    private fun isKeepAliveEnabled(context: Context): Boolean = try {
        Prefs(context).floatingKeepAliveEnabled
    } catch (t: Throwable) {
        Log.w(TAG, "Failed to read keep-alive preference before restart", t)
        false
    }

    private fun localizedContext(): Context = LocaleHelper.wrap(this)

    private fun buildKeepAliveNotification(): android.app.Notification {
        val localized = localizedContext()
        ensureChannel(localized)
        val openIntent = KeepAliveNotificationClick.openSettingsIntent(this)
        val pendingIntent = PendingIntent.getActivity(
            this,
            KeepAliveNotificationClick.SETTINGS_PENDING_INTENT_REQUEST_CODE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusText = buildKeepAliveStatusText(localized)
        return NotificationCompat.Builder(localized, CHANNEL_ID)
            .setContentTitle(
                localized.getString(
                    R.string.notif_floating_keep_alive_title,
                    localized.getString(R.string.app_name)
                )
            )
            .setContentText(statusText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(statusText))
            .setSmallIcon(R.drawable.microphone)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun ensureChannel(localized: Context = localizedContext()) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            localized.getString(R.string.notif_channel_floating_keep_alive),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = localized.getString(R.string.notif_channel_floating_keep_alive_desc)
        try {
            notificationManager.createNotificationChannel(channel)
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to create keep-alive channel", e)
        }
    }

    private fun stopForegroundSafely() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to stop foreground", e)
        }
    }

    private fun startNotificationRefreshLoop() {
        if (notificationRefreshJob?.isActive == true) return
        notificationRefreshJob = serviceScope.launch {
            while (isActive) {
                delay(NOTIFICATION_REFRESH_INTERVAL_MS)
                if (!keepAliveStarted) continue
                updateNotification()
            }
        }
    }

    private fun stopNotificationRefreshLoop() {
        notificationRefreshJob?.cancel()
        notificationRefreshJob = null
    }

    private fun updateNotification() {
        val notification = buildKeepAliveNotification()
        try {
            synchronized(notificationStateLock) {
                if (!keepAliveStarted) return
                notificationManager.notify(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to refresh keep-alive notification", t)
        }
    }

    private fun clearNotificationSafely() {
        synchronized(notificationStateLock) {
            stopForegroundSafely()
            try {
                notificationManager.cancel(NOTIFICATION_ID)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to cancel keep-alive notification", t)
            }
        }
    }

    private fun buildKeepAliveStatusText(localized: Context): String {
        val prefs = try {
            Prefs(this)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read prefs for keep-alive notification", t)
            return localized.getString(
                R.string.notif_floating_keep_alive_desc,
                0L,
                localized.getString(R.string.vendor_volc),
                localized.getString(R.string.notif_floating_keep_alive_postproc_disabled)
            )
        }
        val todayChars = getTodayRecognizedChars(prefs)
        val providerId = try {
            prefs.primaryProviderId
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to get keep-alive provider id", t)
            ProviderId.VOLC
        }
        val vendorName = try {
            AsrVendorUi.providerName(localized, providerId.value)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to resolve keep-alive provider name", t)
            providerId.value
        }
        val postProcessStatus = if (prefs.postProcessEnabled && prefs.hasLlmKeys()) {
            localized.getString(R.string.notif_floating_keep_alive_postproc_enabled)
        } else {
            localized.getString(R.string.notif_floating_keep_alive_postproc_disabled)
        }
        return localized.getString(
            R.string.notif_floating_keep_alive_desc,
            todayChars,
            vendorName,
            postProcessStatus
        )
    }

    private fun getTodayRecognizedChars(prefs: Prefs): Long = try {
        val todayKey = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE)
        prefs.getUsageStats().daily[todayKey]?.chars?.coerceAtLeast(0L) ?: 0L
    } catch (t: Throwable) {
        Log.w(TAG, "Failed to load today's usage stats", t)
        0L
    }

    private fun isForegroundServiceStartRejected(t: RuntimeException): Boolean {
        var current: Throwable? = t
        while (current != null) {
            val className = current.javaClass.name
            val message = current.message.orEmpty()
            if (className == "android.app.ForegroundServiceStartNotAllowedException" ||
                className == "android.app.ForegroundServiceTypeException" ||
                message.contains("foreground service type", ignoreCase = true) ||
                message.contains("foreground service", ignoreCase = true)
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }

    private fun String?.safeLogSnippet(): String? {
        if (this.isNullOrBlank()) return null
        return take(160)
    }
}

internal data class StableForegroundStartTransition(
    val generation: Long,
    val rearmStableTimer: Boolean
)

internal object StableForegroundTimerPolicy {
    fun afterAcceptedStart(currentGeneration: Long, foregroundEstablished: Boolean) = StableForegroundStartTransition(
        generation = currentGeneration + 1,
        rearmStableTimer = foregroundEstablished
    )

    fun shouldResetAttempts(
        timerGeneration: Long,
        currentGeneration: Long,
        keepAliveStarted: Boolean,
        userStopped: Boolean,
        startRejected: Boolean
    ): Boolean = timerGeneration == currentGeneration &&
        keepAliveStarted &&
        !userStopped &&
        !startRejected
}
