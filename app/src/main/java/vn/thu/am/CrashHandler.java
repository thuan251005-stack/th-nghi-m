package vn.thu.am;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * Lưu lại thông tin lỗi crash (nếu có) để hiển thị cho người dùng ở lần mở app tiếp theo,
 * tránh tình trạng bị văng ra ngoài mà không biết nguyên nhân.
 */
public class CrashHandler {
    private static final String PREFS = "crash_prefs";
    private static final String KEY_LAST_CRASH = "last_crash";
    private static boolean installed = false;

    public static synchronized void install(Context context) {
        if (installed) return;
        final Context appCtx = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();

        Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
            try {
                StringWriter sw = new StringWriter();
                PrintWriter pw = new PrintWriter(sw);
                pw.println("Luồng: " + thread.getName());
                throwable.printStackTrace(pw);
                String trace = sw.toString();
                if (trace.length() > 3000) {
                    trace = trace.substring(0, 3000) + "\n…";
                }
                SharedPreferences sp = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                sp.edit().putString(KEY_LAST_CRASH, trace).commit();
            } catch (Throwable ignored) {
            }
            if (previous != null) {
                previous.uncaughtException(thread, throwable);
            }
        });
        installed = true;
    }

    public static String consumeLastCrash(Context context) {
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String trace = sp.getString(KEY_LAST_CRASH, null);
        if (trace != null && !trace.isEmpty()) {
            sp.edit().remove(KEY_LAST_CRASH).apply();
            return trace;
        }
        return null;
    }
}
