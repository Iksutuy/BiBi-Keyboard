/** RecognitionService 录音期间的前台服务：避免后台 while-in-use 麦克风被系统静音。 */
package com.brycewg.asrkb.api

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import com.brycewg.asrkb.R
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.floating.KeepAliveNotificationClick

/**
 * Android 11+ 的 while-in-use 麦克风限制：应用退到后台后，audioserver 会对
 * RECORD_AUDIO 做 AppOps(OP_RECORD_AUDIO) 检查并直接静音录音数据
 * （logcat: `audioserver: App op 27 missing, silencing record`）。
 *
 * SpeechRecognizer 绑定 RecognitionService 时客户端（Fcitx）在前台，但真正打开
 * AudioRecord 的是后台的 BiBi 进程；因此 BiBi 必须在会话期间进入
 * FOREGROUND_SERVICE_TYPE_MICROPHONE 前台状态，才能让 audioserver 放行。
 */
internal object RecognitionMicForeground {
    private const val TAG = "RecognitionMicFg"
    private const val CHANNEL_ID = "asr_recognition_microphone"
    private const val NOTIFICATION_ID = 4104
    private const val PENDING_INTENT_REQUEST_CODE = 4104

    fun start(service: Service): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            ensureChannel(service)
            val openIntent = KeepAliveNotificationClick.openSettingsIntent(service)
            val contentIntent = PendingIntent.getActivity(
                service,
                PENDING_INTENT_REQUEST_CODE,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(service, CHANNEL_ID)
                .setContentTitle(service.getString(R.string.notif_recognition_mic_title))
                .setContentText(service.getString(R.string.notif_recognition_mic_desc))
                .setSmallIcon(R.drawable.microphone)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(contentIntent)
                .build()
            service.startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to enter microphone foreground state", t)
            runCatching {
                DebugLogManager.logWarning(
                    service,
                    "keepalive",
                    "recognition_foreground_failed",
                    data = mapOf("error" to t.javaClass.simpleName)
                )
            }
            false
        }
    }

    fun stop(service: Service) {
        try {
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            service.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to leave microphone foreground state", t)
        }
    }

    private fun ensureChannel(service: Service) {
        val manager = service.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            service.getString(R.string.notif_channel_recognition_mic),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = service.getString(R.string.notif_channel_recognition_mic_desc)
        }
        runCatching { manager.createNotificationChannel(channel) }
    }
}
