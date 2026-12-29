package com.dialbridge.companion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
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

    // --- AI answering. All of this state is touched on the main thread only. ---
    private val main = Handler(Looper.getMainLooper())
    private var ringing = false
    private var inCall = false
    private var answerPending = false
    private var aiCall = false      // this app answered the current call for the AI
    private var aiNotified = false  // the PC was told the AI call started

    private val answerTask = Runnable {
        answerPending = false
        if (isRunning && ringing && !inCall && BridgeConfig.isAiAnswerOn(this)) {
            aiCall = SimHelper.answerCall(this)
        }
    }

    private val hangUpTask = Runnable {
        if (aiCall) SimHelper.endCall(this)
    }

    private val phoneReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            @Suppress("DEPRECATION")
            val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            when (state) {
                TelephonyManager.EXTRA_STATE_RINGING -> onRinging(number)
                TelephonyManager.EXTRA_STATE_OFFHOOK -> onCallActive()
                TelephonyManager.EXTRA_STATE_IDLE -> onCallOver()
            }
        }
    }

    private fun onRinging(number: String?) {
        ringing = true
        // Never answer a second call while one is in progress
        if (answerPending || aiCall || inCall) return
        if (!BridgeConfig.isAiAnswerOn(this)) return
        val only = BridgeConfig.getOnlyNumber(this).filter { it.isDigit() }
        if (only.isNotEmpty()) {
            // Android sends this event twice; the caller's number is in only one of them
            val from = number.orEmpty().filter { it.isDigit() }
            if (only.length < 10 || from.length < 10 || from.takeLast(10) != only.takeLast(10)) return
        }
        answerPending = true
        main.postDelayed(answerTask, BridgeConfig.AI_ANSWER_DELAY_MS)
    }

    private fun onCallActive() {
        ringing = false
        inCall = true
        if (aiCall && !aiNotified) {
            aiNotified = true
            main.postDelayed(hangUpTask, BridgeConfig.AI_MAX_CALL_MS)
            scope.launch { PcLink.send(this@BridgeService, "answered") }
        }
    }

    private fun onCallOver() {
        ringing = false
        inCall = false
        answerPending = false
        main.removeCallbacks(answerTask)
        main.removeCallbacks(hangUpTask)
        if (aiNotified) scope.launch { PcLink.send(this@BridgeService, "ended") }
        aiCall = false
        aiNotified = false
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Listening to room ${BridgeConfig.DEFAULT_ROOM_ID}"))
        ContextCompat.registerReceiver(
            this,
            phoneReceiver,
            IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        startSyncLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Tapping Start again puts the service back in the foreground if the phone removed it
        keepForeground(buildNotification("Listening to room ${BridgeConfig.DEFAULT_ROOM_ID}"))
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        try { unregisterReceiver(phoneReceiver) } catch (_: Exception) {}
        main.removeCallbacks(answerTask)
        main.removeCallbacks(hangUpTask)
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
        keepForeground(buildNotification(text))
    }

    /**
     * Some phones quietly take away the foreground status and then freeze the app.
     * Asking for it again on every update keeps the bridge awake.
     */
    private fun keepForeground(notification: Notification) {
        try {
            startForeground(NOTIFICATION_ID, notification)
        } catch (_: Exception) {
            // Android can refuse this while the app is in the background
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        }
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
