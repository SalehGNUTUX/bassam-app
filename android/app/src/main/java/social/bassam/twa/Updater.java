package social.bassam.twa;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * التحديث من إصدارات GitHub (الآلية نفسها في GT-SHARIK). لا يُثبَّت ملف APK إلّا إذا:
 * (1) طابق SHA-256 الخاصّ به ملفّ SHA256SUMS.txt في الإصدار، (2) وكان للحزمة نفسها،
 * (3) وموقّعاً بمفتاح التطبيق المثبّت نفسه، (4) وإصداره أحدث. ثم يطلب أندرويد من المستخدم التأكيد.
 */
final class Updater {
    private static final String API = "https://api.github.com/repos/SalehGNUTUX/bassam-app/releases?per_page=10";
    private static final Pattern HOSTS = Pattern.compile(
            "^(api\\.github\\.com|github\\.com|objects\\.githubusercontent\\.com|release-assets\\.githubusercontent\\.com)$");
    private static final Pattern ASSET = Pattern.compile("^bassam-social-\\d[\\d.]*\\.apk$");
    private static final Pattern VER = Pattern.compile("^v?(\\d+)\\.(\\d+)\\.(\\d+)$");
    static final String ACTION_RESULT = "social.bassam.twa.INSTALL_RESULT";
    private static final long AUTO_INTERVAL_MS = 12L * 60 * 60 * 1000;

    /** إصدار متاح أحدث من المثبّت. */
    static final class Info {
        final String version, notes, apkUrl, apkName, sumsUrl;
        final long size;

        Info(String version, String notes, String apkUrl, String apkName, long size, String sumsUrl) {
            this.version = version; this.notes = notes; this.apkUrl = apkUrl;
            this.apkName = apkName; this.size = size; this.sumsUrl = sumsUrl;
        }

        JSONObject toJson() throws Exception {
            return new JSONObject().put("version", version).put("notes", notes).put("apkUrl", apkUrl)
                    .put("apkName", apkName).put("size", size).put("sumsUrl", sumsUrl);
        }

        static Info fromJson(JSONObject o) {
            return new Info(o.optString("version"), o.optString("notes"), o.optString("apkUrl"),
                    o.optString("apkName"), o.optLong("size"), o.optString("sumsUrl"));
        }
    }

    interface Progress { void on(double fraction); }

    private Updater() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("updates", Context.MODE_PRIVATE);
    }

    static boolean autoEnabled(Context ctx) { return prefs(ctx).getBoolean("auto", true); }

    static void setAutoEnabled(Context ctx, boolean on) { prefs(ctx).edit().putBoolean("auto", on).apply(); }

    // ── الإصدارات ──
    private static int[] ver(String s) {
        Matcher m = VER.matcher(s == null ? "" : s.trim());
        if (!m.matches()) return null;
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
    }

    private static boolean newer(int[] a, int[] b) {
        for (int i = 0; i < 3; i++) if (a[i] != b[i]) return a[i] > b[i];
        return false;
    }

    private static int[] current() {
        int[] v = ver(BuildConfig.VERSION_NAME);
        return v != null ? v : new int[]{0, 0, 0};
    }

    // ── الشبكة: GitHub فقط، وبـ HTTPS فقط، حتى عبر التحويلات ──
    private static HttpURLConnection open(String url, int depth) throws IOException {
        URL u = new URL(url);
        if (!"https".equals(u.getProtocol()) || !HOSTS.matcher(u.getHost()).matches())
            throw new IOException("host not allowed: " + u.getHost());
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "bassam-app-updater");
        c.setRequestProperty("Accept", "api.github.com".equals(u.getHost()) ? "application/vnd.github+json" : "application/octet-stream");
        int code = c.getResponseCode();
        if (code >= 300 && code < 400) {
            String loc = c.getHeaderField("Location");
            c.disconnect();
            if (loc == null || depth > 5) throw new IOException("bad redirect");
            return open(new URL(u, loc).toString(), depth + 1);
        }
        if (code != 200) { c.disconnect(); throw new IOException("HTTP " + code); }
        return c;
    }

    private static String text(String url) throws IOException {
        HttpURLConnection c = open(url, 0);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 4 * 1024 * 1024) throw new IOException("too large");
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    /** يبحث عن إصدار أحدث (يُستدعى خارج الواجهة). يعيد null إن كان المثبّت هو الأحدث. */
    static Info check(Context ctx) throws Exception {
        JSONArray list = new JSONArray(text(API));
        int[] best = null;
        Info found = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.getJSONObject(i);
            int[] v = ver(r.optString("tag_name"));
            if (v == null || r.optBoolean("draft") || r.optBoolean("prerelease")) continue;
            JSONArray assets = r.optJSONArray("assets");
            if (assets == null) continue;
            JSONObject apk = null, sums = null;
            for (int j = 0; j < assets.length(); j++) {
                JSONObject a = assets.getJSONObject(j);
                String name = a.optString("name");
                if (ASSET.matcher(name).matches()) apk = a;
                if ("SHA256SUMS.txt".equals(name)) sums = a;
            }
            if (apk == null || sums == null) continue;
            if (best == null || newer(v, best)) {
                best = v;
                String body = r.optString("body");
                found = new Info(v[0] + "." + v[1] + "." + v[2], body.length() > 3000 ? body.substring(0, 3000) : body,
                        apk.getString("browser_download_url"), apk.getString("name"), apk.optLong("size"),
                        sums.getString("browser_download_url"));
            }
        }
        SharedPreferences.Editor e = prefs(ctx).edit().putLong("lastCheck", System.currentTimeMillis());
        Info result = (best != null && newer(best, current())) ? found : null;
        if (result != null) e.putString("pending", result.toJson().toString());
        else e.remove("pending");
        e.apply();
        return result;
    }

    /** آخر إصدار وُجد ولم يُثبَّت بعد ولم يتخطّه المستخدم، أو null. */
    static Info pending(Context ctx) {
        try {
            String s = prefs(ctx).getString("pending", null);
            if (s == null) return null;
            Info info = Info.fromJson(new JSONObject(s));
            int[] v = ver(info.version);
            if (v == null || !newer(v, current())) return null;
            if (info.version.equals(prefs(ctx).getString("skipped", null))) return null;
            return info;
        } catch (Exception e) {
            return null;
        }
    }

    static void skip(Context ctx, Info info) { prefs(ctx).edit().putString("skipped", info.version).apply(); }

    /** فحص تلقائي في الخلفية، مرّة كلّ 12 ساعة على الأكثر؛ نتيجته تُعرض عند الفتح التالي. */
    static void checkInBackground(Context ctx) {
        final Context app = ctx.getApplicationContext();
        if (!autoEnabled(app)) return;
        if (System.currentTimeMillis() - prefs(app).getLong("lastCheck", 0) < AUTO_INTERVAL_MS) return;
        Thread t = new Thread(() -> {
            try { check(app); } catch (Throwable ignored) { /* بلا اتصال: نعيد المحاولة لاحقاً */ }
        }, "bassam-update-check");
        t.setDaemon(true);
        t.start();
    }

    /** يحتاج أندرويد 8+ إذناً صريحاً لتثبيت التطبيقات؛ يفتح شاشته إن لم يُمنح. */
    static boolean ensureInstallPermission(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return true;
        if (ctx.getPackageManager().canRequestPackageInstalls()) return true;
        ctx.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + ctx.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return false;
    }

    /** ينزّل ويتحقّق ثم يسلّم الملف لمثبّت أندرويد (يُستدعى خارج الواجهة). */
    static void install(Context ctx, Info f, Progress progress) throws Exception {
        String want = null;
        for (String line : text(f.sumsUrl).split("\n")) {
            String[] p = line.trim().split("\\s+");
            if (p.length >= 2 && p[1].replaceFirst("^\\*", "").equals(f.apkName)) { want = p[0].toLowerCase(Locale.ROOT); break; }
        }
        if (want == null || !want.matches("^[0-9a-f]{64}$")) throw new IOException("no checksum");

        File dir = new File(ctx.getCacheDir(), "updates");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File o : old) //noinspection ResultOfMethodCallIgnored
            o.delete();
        File file = new File(dir, "update.apk");

        MessageDigest md = MessageDigest.getInstance("SHA-256");
        HttpURLConnection c = open(f.apkUrl, 0);
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(file)) {
            long total = c.getContentLength() > 0 ? c.getContentLength() : f.size;
            byte[] buf = new byte[128 * 1024];
            long got = 0, last = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                md.update(buf, 0, n);
                got += n;
                if (total > 0 && System.currentTimeMillis() - last > 200) {
                    last = System.currentTimeMillis();
                    progress.on((double) got / total);
                }
            }
        } finally {
            c.disconnect();
        }
        if (!hex(md.digest()).equals(want)) { //noinspection ResultOfMethodCallIgnored
            file.delete(); throw new IOException("checksum mismatch"); }

        PackageManager pm = ctx.getPackageManager();
        PackageInfo archive = pm.getPackageArchiveInfo(file.getPath(), 0);
        PackageInfo mine = pm.getPackageInfo(ctx.getPackageName(), 0);
        if (archive == null) throw new IOException("not an app");
        if (!ctx.getPackageName().equals(archive.packageName)) throw new IOException("other app");
        Set<String> theirs = signers(ctx, file.getPath()), ours = signers(ctx, null);
        if (ours.isEmpty() || !ours.equals(theirs)) throw new IOException("signature mismatch");
        if (versionOf(archive) <= versionOf(mine)) throw new IOException("not newer");
        progress.on(1.0);

        PackageInstaller installer = pm.getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(ctx.getPackageName());
        int sid = installer.createSession(params);
        try (PackageInstaller.Session s = installer.openSession(sid)) {
            try (InputStream in = new FileInputStream(file); OutputStream out = s.openWrite("base.apk", 0, file.length())) {
                byte[] buf = new byte[128 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, 7,
                    new Intent(ACTION_RESULT).setPackage(ctx.getPackageName()), flags);
            s.commit(pi.getIntentSender());
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x));
        return sb.toString();
    }

    /** بصمات شهادات التوقيع لملف APK، أو للتطبيق المثبّت إن كان المسار null. */
    @SuppressWarnings("deprecation")
    private static Set<String> signers(Context ctx, String apk) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        Signature[] sigs;
        if (Build.VERSION.SDK_INT >= 28) {
            PackageInfo info = apk != null ? pm.getPackageArchiveInfo(apk, PackageManager.GET_SIGNING_CERTIFICATES)
                    : pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
            sigs = info == null || info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        } else {
            PackageInfo info = apk != null ? pm.getPackageArchiveInfo(apk, PackageManager.GET_SIGNATURES)
                    : pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES);
            sigs = info == null ? null : info.signatures;
        }
        Set<String> out = new HashSet<>();
        if (sigs != null) for (Signature s : sigs) out.add(hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())));
        return out;
    }

    @SuppressWarnings("deprecation")
    private static long versionOf(PackageInfo p) {
        return Build.VERSION.SDK_INT >= 28 ? p.getLongVersionCode() : p.versionCode;
    }
}
