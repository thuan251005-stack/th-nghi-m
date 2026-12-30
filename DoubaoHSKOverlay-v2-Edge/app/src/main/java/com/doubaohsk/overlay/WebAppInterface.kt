package com.doubaohsk.overlay

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.JavascriptInterface

class WebAppInterface(private val context: Context) {

    @JavascriptInterface
    fun copyToClipboard(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText("Doubao Prompt", text)
        clipboard.setPrimaryClip(clip)
    }

    @JavascriptInterface
    fun getApiKey(): String = AppPrefs.getApiKey(context)

    @JavascriptInterface
    fun getActiveKeyIndex(): Int = AppPrefs.getActiveKeyIndex(context)

    @JavascriptInterface
    fun setActiveKeyIndex(index: Int) {
        AppPrefs.setActiveKeyIndex(context, index)
    }
}
