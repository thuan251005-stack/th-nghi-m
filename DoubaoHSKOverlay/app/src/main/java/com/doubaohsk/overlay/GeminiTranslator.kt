package com.doubaohsk.overlay

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object GeminiTranslator {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private fun shouldRotateKey(httpCode: Int, errorMessage: String): Boolean {
        if (httpCode == 429 || httpCode == 401 || httpCode == 403) return true
        val lower = errorMessage.lowercase()
        return lower.contains("quota") ||
            lower.contains("rate") ||
            lower.contains("limit") ||
            lower.contains("expired") ||
            lower.contains("api key") ||
            lower.contains("exhausted") ||
            lower.contains("invalid")
    }

    suspend fun translateToVietnamese(context: Context, chinese: String): String =
        withContext(Dispatchers.IO) {
            val keys = AppPrefs.getApiKeys(context)
            if (keys.isEmpty()) {
                return@withContext "(Chưa nhập Gemini API Key)"
            }

            val startIdx = AppPrefs.getActiveKeyIndex(context)
            val prompt =
                "Dịch câu tiếng Trung sau sang tiếng Việt tự nhiên, ngắn gọn (chỉ trả về bản dịch, không giải thích):\n$chinese"

            val bodyJson = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", prompt))
                        )
                    )
                )
            }
            val payload = bodyJson.toString()

            var lastError = ""
            for (offset in keys.indices) {
                val idx = (startIdx + offset) % keys.size
                val key = keys[idx]
                val url =
                    "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent?key=$key"

                val request = Request.Builder()
                    .url(url)
                    .post(payload.toRequestBody(JSON_MEDIA))
                    .build()

                try {
                    client.newCall(request).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            val msg = runCatching {
                                JSONObject(raw).optJSONObject("error")?.optString("message")
                            }.getOrNull().orEmpty()
                            lastError = "Key #${idx + 1}: ${msg.ifBlank { "HTTP ${resp.code}" }}"
                            if (shouldRotateKey(resp.code, msg)) {
                                // Try next key in the pool
                                return@use
                            } else {
                                return@withContext "(Lỗi dịch: $lastError)"
                            }
                        }

                        val root = JSONObject(raw)
                        val text = root.optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            ?.trim()

                        if (!text.isNullOrBlank()) {
                            if (idx != startIdx) {
                                AppPrefs.setActiveKeyIndex(context, idx)
                            }
                            return@withContext text
                        } else {
                            lastError = "Key #${idx + 1}: Không có bản dịch"
                        }
                    }
                } catch (e: Exception) {
                    return@withContext "(Lỗi mạng: ${e.localizedMessage ?: "unknown"})"
                }
            }

            if (keys.size > 1) {
                "(Tất cả ${keys.size} API Key đều lỗi/hết quota. $lastError)"
            } else {
                "(Lỗi dịch: $lastError)"
            }
        }
}
