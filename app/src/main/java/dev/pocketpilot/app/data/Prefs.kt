package dev.pocketpilot.app.data

import android.content.Context

/**
 * 本地配置。API Key 只保存在应用私有 SharedPreferences 中，不会上传到任何第三方服务。
 * （见 README 的“隐私与安全”一节；如需更强保护可换成 EncryptedSharedPreferences。）
 */
class Prefs(context: Context) {

    private val sp = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var baseUrl: String
        get() = sp.getString(KEY_BASE_URL, DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        set(value) = sp.edit().putString(KEY_BASE_URL, value.trim()).apply()

    var apiKey: String
        get() = sp.getString(KEY_API_KEY, "") ?: ""
        set(value) = sp.edit().putString(KEY_API_KEY, value.trim()).apply()

    var model: String
        get() = sp.getString(KEY_MODEL, DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = sp.edit().putString(KEY_MODEL, value.trim()).apply()

    var maxSteps: Int
        get() = sp.getInt(KEY_MAX_STEPS, DEFAULT_MAX_STEPS)
        set(value) = sp.edit().putInt(KEY_MAX_STEPS, value.coerceIn(1, 60)).apply()

    var settleMs: Int
        get() = sp.getInt(KEY_SETTLE_MS, DEFAULT_SETTLE_MS)
        set(value) = sp.edit().putInt(KEY_SETTLE_MS, value.coerceIn(200, 5000)).apply()

    var historyKeepRecent: Int
        get() = sp.getInt(KEY_HISTORY_KEEP, 3)
        set(value) = sp.edit().putInt(KEY_HISTORY_KEEP, value.coerceIn(1, 8)).apply()

    companion object {
        private const val NAME = "pocketpilot"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL = "model"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_SETTLE_MS = "settle_ms"
        private const val KEY_HISTORY_KEEP = "history_keep"

        const val DEFAULT_BASE_URL = "https://api.deepseek.com/v1"
        const val DEFAULT_MODEL = "deepseek-chat"
        const val DEFAULT_MAX_STEPS = 20
        const val DEFAULT_SETTLE_MS = 900
    }
}
