package com.dialbridge.companion

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Tells AI Desk on the PC when an AI call starts and ends.
 * Sends only a time, a state word and a signature. No phone numbers and no sound.
 */
object PcLink {

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    // Home or office network addresses only, so nothing is sent to the internet unencrypted
    private val PRIVATE_ADDRESS =
        Regex("""^(10\.\d{1,3}|192\.168|172\.(1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}:\d{2,5}$""")

    fun isValidAddress(address: String): Boolean = PRIVATE_ADDRESS.matches(address)

    /** Returns null when the PC accepted it, or a short reason. Blocks: call off the main thread. */
    fun send(context: Context, state: String): String? {
        val address = BridgeConfig.getPcAddress(context)
        val code = BridgeConfig.getLinkCode(context)
        if (!isValidAddress(address)) return "Enter the PC address shown by AI Desk"
        if (code.isBlank()) return "Enter the link code from AI Desk"
        return try {
            val ts = System.currentTimeMillis()
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(code.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val sig = mac.doFinal("$ts.$state".toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val body = JSONObject().put("ts", ts).put("state", state).put("sig", sig).toString()
            val request = Request.Builder()
                .url("http://$address/call-event")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    null
                } else {
                    val text = response.body?.string().orEmpty()
                    val reason = try { JSONObject(text).optString("error") } catch (_: Exception) { "" }
                    reason.ifBlank { "The PC refused (${response.code})" }
                }
            }
        } catch (_: Exception) {
            "Could not reach the PC. Check Wi-Fi, the address and that AI Desk is open."
        }
    }
}
