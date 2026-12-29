package vn.thu.am;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Gọi Gemini trực tiếp; prompt chuyển từ /api/ai và /api/pronunciation trong main.py. */
public class GeminiApi {
    public interface Done { void on(String text, boolean ok); }

    public static void call(Context ctx, String system, JSONArray contents, boolean json, Done done) {
        SharedPreferences p = ctx.getSharedPreferences("chang2_prefs", Context.MODE_PRIVATE);
        String key = p.getString("gemini_api_key", "").trim();
        String model = p.getString("gemini_model", TranslationHelper.DEFAULT_GEMINI_MODEL).trim();
        Handler ui = new Handler(Looper.getMainLooper());
        if (key.isEmpty()) { done.on("Hãy nhập Gemini API key trong Cài đặt.", false); return; }
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                JSONObject body = new JSONObject()
                        .put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", system))))
                        .put("contents", contents);
                if (json) body.put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
                c = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection();
                c.setRequestMethod("POST");
                c.setConnectTimeout(12000);
                c.setReadTimeout(90000);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                c.setRequestProperty("x-goog-api-key", key);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = c.getResponseCode();
                if (code != 200) {
                    String errDetail = "";
                    try (InputStream es = c.getErrorStream()) {
                        if (es != null) {
                            ByteArrayOutputStream ebuf = new ByteArrayOutputStream();
                            byte[] eb = new byte[4096];
                            for (int en; (en = es.read(eb)) > 0; ) ebuf.write(eb, 0, en);
                            errDetail = ebuf.toString("UTF-8").replace('\n', ' ').trim();
                            if (errDetail.length() > 160) errDetail = errDetail.substring(0, 160) + "…";
                        }
                    } catch (Throwable ignored) {}
                    throw new IllegalStateException(code == 429
                            ? "Gemini đang giới hạn lượt, thử lại sau."
                            : "Gemini lỗi HTTP " + code + (errDetail.isEmpty() ? "" : ": " + errDetail));
                }
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                try (InputStream is = c.getInputStream()) {
                    byte[] b = new byte[8192];
                    for (int n; (n = is.read(b)) > 0; ) buf.write(b, 0, n);
                }
                JSONArray parts = new JSONObject(buf.toString("UTF-8")).getJSONArray("candidates")
                        .getJSONObject(0).getJSONObject("content").getJSONArray("parts");
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < parts.length(); i++) {
                    JSONObject part = parts.getJSONObject(i);
                    if (!part.optBoolean("thought")) out.append(part.optString("text"));
                }
                String text = out.toString().trim();
                ui.post(() -> done.on(text, true));
            } catch (Throwable t) {
                ui.post(() -> done.on(SpeechPipeline.safeMessage(t), false));
            } finally {
                if (c != null) c.disconnect();
            }
        }).start();
    }

    public static JSONObject turn(String role, JSONObject part) throws org.json.JSONException {
        return new JSONObject().put("role", role).put("parts", new JSONArray().put(part));
    }
}
