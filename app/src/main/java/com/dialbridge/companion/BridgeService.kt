package com.dialbridge.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class BridgeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Listening to room ${BridgeConfig.DEFAULT_ROOM_ID}"))
        startSyncLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startSyncLoop() {
        scope.launch {
            while (isActive) {
                val baseUrl = BridgeConfig.getServerUrl(this@BridgeService).trimEnd('/')
                val apiKey = BridgeConfig.getApiKey(this@BridgeService)

                if (baseUrl.startsWith("https://") && apiKey.isNotBlank()) {
                    try {
                        val request = Request.Builder()
                            .url("$baseUrl/api/device/commands")
                            .header("Authorization", "Bearer $apiKey")
                            .get()
                            .build()

                        client.newCall(request).execute().use { response ->
                            if (response.isSuccessful) {
                                val bodyStr = response.body?.string().orEmpty()
                                val json = org.json.JSONObject(bodyStr.ifBlank { "{}" })
                                val commands = json.optJSONArray("commands")
                                if (commands != null) {
                                    for (i in 0 until commands.length()) {
                                        // Stop may be tapped while a request is in flight
                                        if (!isRunning) break
                                        val cmd = commands.optJSONObject(i) ?: continue
                                        val type = cmd.optString("type").lowercase()
                                        val action = cmd.optString("command").ifBlank { cmd.optString("action") }.uppercase()
                                        val simSlot = cmd.optInt("simSlot", BridgeConfig.getDefaultSimSlot(this@BridgeService)).coerceIn(1, 2)
                                        val number = cmd.optString("number")
                                        val message = cmd.optString("message")
                                        when {
                                            type == "call.place" || action == "PLACE_CALL" || action == "CALL" -> {
                                                if (number.isNotBlank()) SimHelper.placeCall(this@BridgeService, number, simSlot)
                                            }
                                            type == "call.answer" || action == "ANSWER_CALL" || action == "ANSWER" -> {
                                                SimHelper.answerCall(this@BridgeService)
                                            }
                                            type == "call.end" || action == "END_CALL" -> {
                                                SimHelper.endCall(this@BridgeService)
                                            }
                                            type == "sms.send" || action == "SEND_SMS" -> {
                                                if (number.isNotBlank() && message.isNotBlank()) {
                                                    SimHelper.sendSms(this@BridgeService, number, message, simSlot)
                                                }
                                            }
                                        }
                                    }
                                }
                                updateNotification("Connected to room ${BridgeConfig.DEFAULT_ROOM_ID}")
                            } else {
                                updateNotification("Auth check HTTP ${response.code}")
                            }
                        }
                    } catch (_: Exception) {
                        updateNotification("Reconnecting to DialBridge...")
                    }
                } else {
                    updateNotification("Add HTTPS URL and API key in app")
                }

                delay(3_000L)
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "DialBridge Companion",
                NotificationManager.IMPORTANCE_LOW,
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("DialBridge Companion")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_phone_call)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        if (!isRunning) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        /** True only while the bridge is on. Nothing is forwarded or executed otherwise. */
        @Volatile
        var isRunning = false
            private set

        private const val CHANNEL_ID = "dialbridge_bridge_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
