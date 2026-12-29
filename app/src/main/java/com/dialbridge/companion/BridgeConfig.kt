package com.dialbridge.companion

import android.content.Context

object BridgeConfig {
    const val DEFAULT_SERVER_URL = "https://dilbridge-750900219956.asia-east1.run.app"
    const val DEFAULT_ROOM_ID = "rm_b5860906"
    const val DEFAULT_PAIRING_CODE = "864453"

    private const val PREFS_NAME = "dialbridge_prefs"
    private const val KEY_SERVER_URL = "server_url"
    private const val KEY_API_KEY = "api_key"
    private const val KEY_SIM_SLOT = "default_sim_slot"
    private const val KEY_AI_ANSWER = "ai_answer"
    private const val KEY_PC_ADDRESS = "pc_address"
    private const val KEY_LINK_CODE = "link_code"
    private const val KEY_ONLY_NUMBER = "only_number"

    /** How long the phone rings before the AI answers. */
    const val AI_ANSWER_DELAY_MS = 3_000L

    /** An AI call is ended after this long, whatever happens on the PC. */
    const val AI_MAX_CALL_MS = 10 * 60_000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isAiAnswerOn(context: Context): Boolean = prefs(context).getBoolean(KEY_AI_ANSWER, false)

    fun getPcAddress(context: Context): String = prefs(context).getString(KEY_PC_ADDRESS, "") ?: ""

    fun getLinkCode(context: Context): String = prefs(context).getString(KEY_LINK_CODE, "") ?: ""

    /** When set, the AI answers calls from this number only. Empty means all callers. */
    fun getOnlyNumber(context: Context): String = prefs(context).getString(KEY_ONLY_NUMBER, "") ?: ""

    fun setAiAnswer(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AI_ANSWER, on).apply()
    }

    fun saveAi(context: Context, on: Boolean, pcAddress: String, linkCode: String, onlyNumber: String) {
        prefs(context).edit()
            .putBoolean(KEY_AI_ANSWER, on)
            .putString(KEY_PC_ADDRESS, pcAddress.trim())
            .putString(KEY_LINK_CODE, linkCode.trim())
            .putString(KEY_ONLY_NUMBER, onlyNumber.trim())
            .apply()
    }

    fun getServerUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
    }

    fun getApiKey(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_API_KEY, "") ?: ""
    }

    fun getDefaultSimSlot(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_SIM_SLOT, 1).coerceIn(1, 2)
    }

    fun save(context: Context, serverUrl: String, apiKey: String, simSlot: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVER_URL, serverUrl.trim().trimEnd('/'))
            .putString(KEY_API_KEY, apiKey.trim())
            .putInt(KEY_SIM_SLOT, simSlot.coerceIn(1, 2))
            .apply()
    }
}
