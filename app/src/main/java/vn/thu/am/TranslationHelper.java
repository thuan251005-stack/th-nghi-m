package vn.thu.am;

import android.os.SystemClock;

import com.github.houbb.pinyin.constant.enums.PinyinStyleEnum;
import com.github.houbb.pinyin.util.PinyinHelper;
import com.google.mlkit.common.model.DownloadConditions;
import com.google.mlkit.nl.translate.TranslateLanguage;
import com.google.mlkit.nl.translate.Translation;
import com.google.mlkit.nl.translate.Translator;
import com.google.mlkit.nl.translate.TranslatorOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Hỗ trợ Chặng 2:
 * - Pinyin có dấu (hỗ trợ từ đa âm nhờ phân đoạn từ của com.github.houbb:pinyin)
 * - Dịch chính: Microsoft Edge Translate (endpoint từ main.py của bạn, không cần API key)
 * - Dự phòng offline: Google ML Kit Translation Trung -> Việt (tự dùng khi mất mạng hoặc Edge lỗi)
 * - Dịch lại từng câu: Gemini REST API (key do người dùng tự nhập trong Cài đặt)
 */
public class TranslationHelper {
    public static final String DEFAULT_GEMINI_MODEL = "gemini-3.5-flash";

    private static final String EDGE_ENDPOINT =
            "https://edge.microsoft.com/translate/translatetext?from=zh-Hans&to=vi&isEnterpriseClient=false";
    private static final String EDGE_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36 Edg/124.0";
    private static final long EDGE_COOLDOWN_MS = 60_000L;

    public interface StatusCallback {
        void onStatus(String message, boolean isError);
    }

    public interface TranslateCallback {
        void onSuccess(String translatedText, String sourceTag);
        void onError(String vietnameseError);
    }

    private final ExecutorService edgeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "EdgeTranslateThread");
        t.setDaemon(true);
        return t;
    });

    private Translator translator;
    private volatile boolean modelReady = false;
    private volatile boolean downloading = false;
    private volatile long edgeDownUntilElapsedMs = 0L;

    public static String toPinyin(String hanzi) {
        if (hanzi == null || hanzi.trim().isEmpty()) return "";
        try {
            return PinyinHelper.toPinyin(hanzi, PinyinStyleEnum.DEFAULT);
        } catch (Throwable t) {
            return "";
        }
    }

    public void initOfflineTranslator(StatusCallback statusCb) {
        if (translator == null) {
            TranslatorOptions options = new TranslatorOptions.Builder()
                    .setSourceLanguage(TranslateLanguage.CHINESE)
                    .setTargetLanguage(TranslateLanguage.VIETNAMESE)
                    .build();
            translator = Translation.getClient(options);
        }
        if (modelReady || downloading) return;

        downloading = true;
        if (statusCb != null) {
            statusCb.onStatus("Dịch chính: Edge · Dự phòng offline: đang kiểm tra ML Kit (~30 MB)…", false);
        }

        DownloadConditions conditions = new DownloadConditions.Builder().build();
        translator.downloadModelIfNeeded(conditions)
                .addOnSuccessListener(unused -> {
                    modelReady = true;
                    downloading = false;
                    if (statusCb != null) {
                        statusCb.onStatus("Dịch chính: Edge · Dự phòng offline: ML Kit sẵn sàng", false);
                    }
                })
                .addOnFailureListener(e -> {
                    downloading = false;
                    if (statusCb != null) {
                        statusCb.onStatus("Dịch chính: Edge · ML Kit chưa tải được: " + SpeechPipeline.safeMessage(e), false);
                    }
                });
    }

    /**
     * Ưu tiên dịch bằng Edge Translate; nếu Edge đang nghỉ/lỗi hoặc mất mạng thì tự rơi về ML Kit offline.
     */
    public void translateAuto(String text, TranslateCallback cb) {
        if (text == null || text.trim().isEmpty()) return;

        if (SystemClock.elapsedRealtime() < edgeDownUntilElapsedMs) {
            translateOffline(text, cb);
            return;
        }

        edgeExecutor.execute(() -> {
            try {
                String result = translateWithEdgeSync(text);
                if (result != null && !result.trim().isEmpty()) {
                    if (cb != null) cb.onSuccess(result.trim(), "Edge");
                } else {
                    translateOffline(text, cb);
                }
            } catch (Throwable t) {
                edgeDownUntilElapsedMs = SystemClock.elapsedRealtime() + EDGE_COOLDOWN_MS;
                translateOffline(text, cb);
            }
        });
    }

    private String translateWithEdgeSync(String text) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(EDGE_ENDPOINT);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", EDGE_USER_AGENT);

            String body = new JSONArray().put(text).toString();
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String respText = readAll(is);
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("Edge HTTP " + code);
            }

            JSONArray arr = new JSONArray(respText);
            if (arr.length() == 0) return "";
            JSONObject first = arr.getJSONObject(0);
            JSONArray translations = first.optJSONArray("translations");
            if (translations == null || translations.length() == 0) return "";
            return translations.getJSONObject(0).optString("text", "").trim();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public void translateOffline(String text, TranslateCallback cb) {
        if (text == null || text.trim().isEmpty()) return;
        if (translator == null) {
            if (cb != null) cb.onError("Edge tạm lỗi và bộ dịch offline chưa khởi tạo.");
            return;
        }
        if (!modelReady) {
            if (!downloading) {
                initOfflineTranslator(null);
            }
            if (cb != null) cb.onError("Edge tạm lỗi · đang chờ tải gói offline ML Kit…");
            return;
        }

        translator.translate(text)
                .addOnSuccessListener(result -> {
                    if (cb != null) cb.onSuccess(result != null ? result.trim() : "", "MLKit");
                })
                .addOnFailureListener(e -> {
                    if (cb != null) cb.onError("Lỗi dịch (Edge & ML Kit): " + SpeechPipeline.safeMessage(e));
                });
    }

    public static void askGemini(String apiKey, String modelName, String prompt, TranslateCallback cb) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String cleanKey = apiKey != null ? apiKey.trim() : "";
                if (cleanKey.isEmpty()) {
                    cb.onError("Chưa nhập Gemini API key. Hãy mở nút Cài đặt ở màn hình chính để nhập.");
                    return;
                }
                String model = (modelName != null && !modelName.trim().isEmpty())
                        ? modelName.trim()
                        : DEFAULT_GEMINI_MODEL;

                String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/"
                        + model + ":generateContent";
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(25000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("x-goog-api-key", cleanKey);

                JSONObject part = new JSONObject().put("text", prompt);
                JSONObject content = new JSONObject().put("parts", new JSONArray().put(part));
                JSONObject body = new JSONObject().put("contents", new JSONArray().put(content));

                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String respText = readAll(is);

                if (code < 200 || code >= 300) {
                    if (code == 400 || code == 401 || code == 403) {
                        cb.onError("API key hoặc model không hợp lệ (HTTP " + code + ").");
                    } else if (code == 429) {
                        cb.onError("Vượt giới hạn tốc độ Gemini (HTTP 429). Chờ một chút rồi thử lại.");
                    } else {
                        cb.onError("Gemini lỗi HTTP " + code + ": " + shortSnippet(respText));
                    }
                    return;
                }

                JSONObject json = new JSONObject(respText);
                JSONArray candidates = json.optJSONArray("candidates");
                if (candidates == null || candidates.length() == 0) {
                    cb.onError("Gemini không trả về phản hồi.");
                    return;
                }
                JSONObject c0 = candidates.getJSONObject(0);
                JSONObject contentObj = c0.optJSONObject("content");
                JSONArray parts = contentObj != null ? contentObj.optJSONArray("parts") : null;
                if (parts == null || parts.length() == 0) {
                    cb.onError("Phản hồi Gemini trống.");
                    return;
                }
                String reply = parts.getJSONObject(0).optString("text", "").trim();
                if (reply.isEmpty()) {
                    cb.onError("Phản hồi Gemini trống.");
                } else {
                    cb.onSuccess(reply, "Gemini");
                }
            } catch (Throwable t) {
                cb.onError("Lỗi gọi Gemini: " + SpeechPipeline.safeMessage(t));
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }, "GeminiAssistantThread").start();
    }

    public static void translateWithGemini(String apiKey, String modelName, String hanzi, TranslateCallback cb) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                String cleanKey = apiKey != null ? apiKey.trim() : "";
                if (cleanKey.isEmpty()) {
                    cb.onError("Chưa nhập Gemini API key. Hãy mở nút Cài đặt để nhập.");
                    return;
                }
                String model = (modelName != null && !modelName.trim().isEmpty())
                        ? modelName.trim()
                        : DEFAULT_GEMINI_MODEL;

                String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/"
                        + model + ":generateContent";
                URL url = new URL(endpoint);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(12000);
                conn.setReadTimeout(20000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("x-goog-api-key", cleanKey);

                String prompt = "Hãy dịch câu thoại phim/anime tiếng Trung sau sang tiếng Việt tự nhiên, ngắn gọn. "
                        + "Chỉ trả về đúng câu dịch tiếng Việt, không giải thích thêm:\n" + hanzi;

                JSONObject part = new JSONObject().put("text", prompt);
                JSONObject content = new JSONObject().put("parts", new JSONArray().put(part));
                JSONObject body = new JSONObject().put("contents", new JSONArray().put(content));

                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                String respText = readAll(is);

                if (code < 200 || code >= 300) {
                    if (code == 400 || code == 401 || code == 403) {
                        cb.onError("API key hoặc model không hợp lệ (HTTP " + code + "). Hãy kiểm tra trong Cài đặt.");
                    } else if (code == 429) {
                        cb.onError("Vượt giới hạn tốc độ Gemini (HTTP 429). Chờ một chút rồi thử lại.");
                    } else {
                        cb.onError("Gemini lỗi HTTP " + code + ": " + shortSnippet(respText));
                    }
                    return;
                }

                JSONObject json = new JSONObject(respText);
                JSONArray candidates = json.optJSONArray("candidates");
                if (candidates == null || candidates.length() == 0) {
                    cb.onError("Gemini không trả về kết quả dịch.");
                    return;
                }
                JSONObject c0 = candidates.getJSONObject(0);
                JSONObject contentObj = c0.optJSONObject("content");
                JSONArray parts = contentObj != null ? contentObj.optJSONArray("parts") : null;
                if (parts == null || parts.length() == 0) {
                    cb.onError("Phản hồi Gemini trống.");
                    return;
                }
                String translated = parts.getJSONObject(0).optString("text", "").trim();
                if (translated.isEmpty()) {
                    cb.onError("Phản hồi Gemini trống.");
                } else {
                    cb.onSuccess(translated, "Gemini");
                }
            } catch (Throwable t) {
                cb.onError("Lỗi gọi Gemini: " + SpeechPipeline.safeMessage(t));
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }, "GeminiTranslateThread").start();
    }

    private static String readAll(InputStream is) {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Throwable ignored) {
        }
        return sb.toString().trim();
    }

    private static String shortSnippet(String s) {
        if (s == null) return "";
        String clean = s.replace('\n', ' ').trim();
        return clean.length() > 100 ? clean.substring(0, 100) + "…" : clean;
    }

    public void close() {
        edgeExecutor.shutdown();
        try {
            edgeExecutor.awaitTermination(8, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        modelReady = false;
        downloading = false;
        if (translator != null) {
            try {
                translator.close();
            } catch (Throwable ignored) {
            }
            translator = null;
        }
    }
}
