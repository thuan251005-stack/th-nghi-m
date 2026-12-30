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

/**
 * Uses Gemini ONLY on-demand for smart tasks that Edge/Google Translate cannot do:
 * suggesting natural Chinese replies during a live Doubao call.
 * Supports automatic round-robin rotation across multiple Gemini API keys.
 */
object GeminiAssistant {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val MODEL = "gemini-3.8-flash"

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

    suspend fun suggestReplies(context: Context, lastChineseSentence: String): String =
        withContext(Dispatchers.IO) {
            val keys = AppPrefs.getApiKeys(context)
            if (keys.isEmpty()) {
                return@withContext "Chưa nhập Gemini API Key trong App (chỉ cần key cho nút Gợi ý trả lời & AI tối ưu đề; còn Dịch Việt đang chạy miễn phí bằng Edge Translate)."
            }

            val prompt = buildString {
                append("Bạn là gia sư luyện nói tiếng Trung giao tiếp tự nhiên cho người Việt.
")
                append("Doubao vừa nói: "").append(lastChineseSentence).append(""
")
                append("Hãy gợi ý đúng 2 cách trả lời tiếng Trung ngắn gọn, tự nhiên như người bản xứ nói chuyện ngoài đời:
")
                append("1) Cách đơn giản dễ nói
")
                append("2) Cách tự nhiên hơn
")
                append("Mỗi cách ghi đúng 3 dòng ngắn: Chữ Hán / Pinyin / Nghĩa tiếng Việt. Không giải thích dài.")
            }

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
            val startIdx = AppPrefs.getActiveKeyIndex(context)

            var lastError = ""
            for (offset in keys.indices) {
                val idx = (startIdx + offset) % keys.size
                val key = keys[idx]
                val url =
                    "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent?key=$key"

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
                                return@use
                            } else {
                                return@withContext "Lỗi Gemini: $lastError"
                            }
                        }

                        val text = JSONObject(raw)
                            .optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            ?.trim()

                        if (!text.isNullOrBlank()) {
                            if (idx != startIdx) AppPrefs.setActiveKeyIndex(context, idx)
                            return@withContext text
                        }
                        lastError = "Key #${idx + 1}: Không có phản hồi"
                    }
                } catch (e: Exception) {
                    return@withContext "Lỗi mạng: ${e.localizedMessage ?: "unknown"}"
                }
            }

            if (keys.size > 1) {
                "Tất cả ${keys.size} API Key đều lỗi/hết quota ($lastError)"
            } else {
                "Lỗi Gemini: $lastError"
            }
        }
}
