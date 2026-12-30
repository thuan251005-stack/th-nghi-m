package com.doubaohsk.overlay

import android.content.Context

object AppPrefs {
    private const val PREF_NAME = "doubao_hsk_prefs"
    private const val KEY_API_KEY = "gemini_api_key"
    private const val KEY_ACTIVE_KEY_INDEX = "gemini_active_key_index"
    private const val KEY_TARGET_PACKAGE = "target_package"
    private const val KEY_SHOW_PINYIN = "show_pinyin"
    private const val KEY_SHOW_VI = "show_vi"
    private const val KEY_SHOW_HANZI = "show_hanzi"
    private const val KEY_OVERLAY_W = "overlay_width_px"
    private const val KEY_OVERLAY_H = "overlay_height_px"

    const val DEFAULT_DOUBAO_PACKAGE = "com.larus.nova"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** Raw multi-line text stored in SharedPreferences. */
    fun getApiKey(context: Context): String =
        prefs(context).getString(KEY_API_KEY, "")?.trim().orEmpty()

    fun setApiKey(context: Context, rawKeys: String) {
        val cleaned = parseKeys(rawKeys).joinToString("\n")
        prefs(context).edit()
            .putString(KEY_API_KEY, cleaned)
            .putInt(KEY_ACTIVE_KEY_INDEX, 0)
            .apply()
    }

    /** Parses one or more API keys separated by newlines, commas, or semicolons. */
    fun getApiKeys(context: Context): List<String> = parseKeys(getApiKey(context))

    fun parseKeys(raw: String): List<String> =
        raw.split(Regex("[\\r\\n,;]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun getActiveKeyIndex(context: Context): Int {
        val keys = getApiKeys(context)
        if (keys.isEmpty()) return 0
        val idx = prefs(context).getInt(KEY_ACTIVE_KEY_INDEX, 0)
        return idx.coerceIn(0, keys.lastIndex)
    }

    fun setActiveKeyIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_ACTIVE_KEY_INDEX, index.coerceAtLeast(0)).apply()
    }

    fun getTargetPackage(context: Context): String =
        prefs(context).getString(KEY_TARGET_PACKAGE, DEFAULT_DOUBAO_PACKAGE)?.trim().orEmpty()

    fun setTargetPackage(context: Context, pkg: String) {
        prefs(context).edit().putString(KEY_TARGET_PACKAGE, pkg.trim()).apply()
    }

    fun isShowPinyin(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_PINYIN, true)

    fun setShowPinyin(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_PINYIN, value).apply()
    }

    fun isShowVi(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_VI, true)

    fun setShowVi(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_VI, value).apply()
    }

    fun isShowHanzi(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_HANZI, true)

    fun setShowHanzi(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_HANZI, value).apply()
    }

    fun getOverlayWidth(context: Context): Int =
        prefs(context).getInt(KEY_OVERLAY_W, 0)

    fun getOverlayHeight(context: Context): Int =
        prefs(context).getInt(KEY_OVERLAY_H, 0)

    fun setOverlaySize(context: Context, widthPx: Int, heightPx: Int) {
        prefs(context).edit()
            .putInt(KEY_OVERLAY_W, widthPx)
            .putInt(KEY_OVERLAY_H, heightPx)
            .apply()
    }
}
