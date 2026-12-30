package com.doubaohsk.overlay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Free live translation using Microsoft Edge Translate (primary)
 * with automatic fallback to Google Translate GTX — zero Gemini quota used.
 */
object EdgeTranslator {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val EDGE_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36 Edg/124.0"

    @Volatile
    private var edgeDownUntil = 0L

    @Volatile
    private var googleDownUntil = 0L

    suspend fun translateToVietnamese(chinese: String): String =
        withContext(Dispatchers.IO) {
            val text = chinese.trim()
            if (text.isEmpty()) return@withContext ""

            val now = System.currentTimeMillis()
            val errors = mutableListOf<String>()

            // Layer 1: Microsoft Edge Translate
            if (now >= edgeDownUntil) {
                val edgeResult = tryEdge(text)
                if (edgeResult.first != null) return@withContext edgeResult.first!!
                errors.add("Edge: ${edgeResult.second}")
                edgeDownUntil = now + 60_000L
            }

            // Layer 2: Google Translate GTX fallback
            if (now >= googleDownUntil) {
                val googleResult = tryGoogle(text)
                if (googleResult.first != null) return@withContext googleResult.first!!
                errors.add("Google: ${googleResult.second}")
                googleDownUntil = now + 60_000L
            }

            "(Không dịch được: ${errors.joinToString(" | ").ifBlank { "Edge/Google tạm nghỉ" }})"
        }

    private fun tryEdge(text: String): Pair<String?, String> {
        return try {
            val url =
                "https://edge.microsoft.com/translate/translatetext?from=zh-Hans&to=vi&isEnterpriseClient=false"
            val body = JSONArray().put(text).toString().toRequestBody(JSON_MEDIA)
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", EDGE_UA)
                .header("Content-Type", "application/json")
                .post(body)
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return null to "HTTP ${resp.code}"
                }
                val arr = JSONArray(raw)
                val translated = arr.optJSONObject(0)
                    ?.optJSONArray("translations")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.trim()
                if (!translated.isNullOrBlank()) translated to "" else null to "rỗng"
            }
        } catch (e: Exception) {
            null to (e.localizedMessage ?: "lỗi mạng")
        }
    }

    private fun tryGoogle(text: String): Pair<String?, String> {
        return try {
            val encoded = URLEncoder.encode(text, "UTF-8")
            val url =
                "https://translate.googleapis.com/translate_a/single?client=gtx&sl=zh-CN&tl=vi&dt=t&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", EDGE_UA)
                .get()
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return null to "HTTP ${resp.code}"
                }
                val root = JSONArray(raw)
                val segments = root.optJSONArray(0) ?: return null to "dữ liệu lỗi"
                val sb = StringBuilder()
                for (i in 0 until segments.length()) {
                    val seg = segments.optJSONArray(i)
                    val part = seg?.optString(0).orEmpty()
                    sb.append(part)
                }
                val translated = sb.toString().trim()
                if (translated.isNotEmpty()) translated to "" else null to "rỗng"
            }
        } catch (e: Exception) {
            null to (e.localizedMessage ?: "lỗi mạng")
        }
    }
}
