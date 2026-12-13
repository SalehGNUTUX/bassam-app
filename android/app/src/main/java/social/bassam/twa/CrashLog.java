package social.bassam.twa;

import android.content.Context;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;

/** سجلّ الأعطال: يُكتب عند التوقّف، ويُقرأ مرّة واحدة عند الفتح التالي ثم يُحذف. لا يُرسَل شيء تلقائياً. */
final class CrashLog {
    private static final String FILE = "crash.txt";

    private CrashLog() {}

    static void install(Context ctx) {
        final Context app = ctx.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                StringWriter sw = new StringWriter();
                PrintWriter pw = new PrintWriter(sw);
                pw.println("Bassam " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
                pw.println("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
                pw.println(Build.MANUFACTURER + " " + Build.MODEL);
                pw.println("Thread: " + thread.getName());
                pw.println();
                error.printStackTrace(pw);
                pw.flush();
                try (FileOutputStream out = new FileOutputStream(new File(app.getFilesDir(), FILE))) {
                    out.write(sw.toString().getBytes(StandardCharsets.UTF_8));
                }
            } catch (Throwable ignored) {
                // لا شيء: الأهمّ ألّا نُخفي العطل الأصلي
            }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    static String readAll(File f) throws java.io.IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** يعيد آخر سجلّ عطل ويحذفه، أو null. */
    static String take(Context ctx) {
        File f = new File(ctx.getFilesDir(), FILE);
        if (!f.exists()) return null;
        try {
            String s = readAll(f);
            return s.isEmpty() ? null : s;
        } catch (Throwable e) {
            return null;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }
}
