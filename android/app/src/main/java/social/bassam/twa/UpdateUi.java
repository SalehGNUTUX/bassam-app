package social.bassam.twa;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.method.ScrollingMovementMethod;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

/** نوافذ التحديث وتقرير الأعطال. كلّ دالة تستدعي done عند انتهاء المستخدم منها. */
final class UpdateUi {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private UpdateUi() {}

    private static AlertDialog.Builder builder(Activity a) {
        boolean night = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        return new AlertDialog.Builder(a, night ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
    }

    private static int dp(Context c, int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    // ── عرض إصدار جديد ──
    static void offer(Activity a, Updater.Info info, Runnable done) {
        String notes = info.notes == null || info.notes.trim().isEmpty() ? "" : "\n\n" + info.notes.trim();
        builder(a)
                .setTitle(a.getString(R.string.updateAvailable, info.version))
                .setMessage(a.getString(R.string.updateCurrent, BuildConfig.VERSION_NAME) + notes)
                .setPositiveButton(R.string.updateNow, (d, w) -> install(a, info, done))
                .setNegativeButton(R.string.later, (d, w) -> done.run())
                .setNeutralButton(R.string.skipVersion, (d, w) -> { Updater.skip(a, info); done.run(); })
                .setOnCancelListener(d -> done.run())
                .show();
    }

    // ── التنزيل والتثبيت ──
    static void install(Activity a, Updater.Info info, Runnable done) {
        if (!Updater.ensureInstallPermission(a)) {
            Toast.makeText(a, R.string.allowInstall, Toast.LENGTH_LONG).show();
            done.run();
            return;
        }
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(a, 24), dp(a, 16), dp(a, 24), dp(a, 8));
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        TextView pct = new TextView(a);
        pct.setText("0%");
        box.addView(bar);
        box.addView(pct);
        AlertDialog dlg = builder(a).setTitle(a.getString(R.string.downloading, info.version))
                .setView(box).setCancelable(false).show();

        // ردّ أندرويد على جلسة التثبيت يُستقبَل هنا والشاشة ظاهرة: منذ أندرويد 14 لا يُسمح بفتح شاشة
        // التأكيد من الخلفية، فتبقى هذه الشاشة مفتوحة حتى يؤكّد المستخدم أو يلغي.
        final BroadcastReceiver[] holder = new BroadcastReceiver[1];
        holder[0] = new BroadcastReceiver() {
            @Override
            @SuppressWarnings("deprecation")
            public void onReceive(Context c, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) a.startActivity(confirm);
                    return;
                }
                try { a.unregisterReceiver(this); } catch (Exception ignored) { }
                dlg.dismiss();
                if (status != PackageInstaller.STATUS_SUCCESS) {
                    // ألغى المستخدم التثبيت أو رفضه النظام: نكمل إلى بسّام
                    Toast.makeText(a, R.string.installCancelled, Toast.LENGTH_SHORT).show();
                    done.run();
                }
            }
        };
        IntentFilter filter = new IntentFilter(Updater.ACTION_RESULT);
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(holder[0], filter, Context.RECEIVER_NOT_EXPORTED);
        else a.registerReceiver(holder[0], filter);

        new Thread(() -> {
            try {
                Updater.install(a, info, f -> MAIN.post(() -> {
                    int p = (int) Math.round(f * 100);
                    bar.setProgress(p);
                    pct.setText(p + "%");
                }));
                MAIN.post(() -> {
                    dlg.setTitle(R.string.confirmInstall);
                    pct.setText("");
                });
            } catch (Throwable e) {
                MAIN.post(() -> {
                    try { a.unregisterReceiver(holder[0]); } catch (Exception ignored) { }
                    dlg.dismiss();
                    builder(a).setTitle(R.string.updateFailed)
                            .setMessage(reason(a, e))
                            .setPositiveButton(android.R.string.ok, (d, w) -> done.run())
                            .setOnCancelListener(d -> done.run())
                            .show();
                });
            }
        }, "bassam-update-install").start();
    }

    private static String reason(Context c, Throwable e) {
        String m = String.valueOf(e.getMessage());
        if (m.contains("checksum")) return c.getString(R.string.errChecksum);
        if (m.contains("signature")) return c.getString(R.string.errSignature);
        if (m.contains("not newer")) return c.getString(R.string.errNotNewer);
        return c.getString(R.string.errNetwork) + "\n(" + m + ")";
    }

    // ── التحقق اليدوي (اختصار «التحقق من التحديثات») ──
    static void manualCheck(Activity a, Runnable done) {
        LinearLayout box = new LinearLayout(a);
        box.setPadding(dp(a, 24), dp(a, 20), dp(a, 24), dp(a, 12));
        box.addView(new ProgressBar(a));
        TextView t = new TextView(a);
        t.setText(R.string.checking);
        t.setPadding(dp(a, 16), dp(a, 10), dp(a, 16), 0);
        box.addView(t);
        AlertDialog wait = builder(a).setView(box).setCancelable(false).show();

        new Thread(() -> {
            Updater.Info info = null;
            Throwable err = null;
            try { info = Updater.check(a); } catch (Throwable e) { err = e; }
            final Updater.Info found = info;
            final Throwable error = err;
            MAIN.post(() -> {
                wait.dismiss();
                if (found != null) { offer(a, found, done); return; }
                boolean auto = Updater.autoEnabled(a);
                builder(a)
                        .setTitle(error == null ? a.getString(R.string.upToDate) : a.getString(R.string.checkFailed))
                        .setMessage(error == null ? a.getString(R.string.updateCurrent, BuildConfig.VERSION_NAME)
                                : a.getString(R.string.errNetwork))
                        .setPositiveButton(android.R.string.ok, (d, w) -> done.run())
                        .setNeutralButton(auto ? R.string.autoOff : R.string.autoOn, (d, w) -> {
                            Updater.setAutoEnabled(a, !auto);
                            Toast.makeText(a, auto ? R.string.autoIsOff : R.string.autoIsOn, Toast.LENGTH_SHORT).show();
                            done.run();
                        })
                        .setOnCancelListener(d -> done.run())
                        .show();
            });
        }, "bassam-update-check").start();
    }

    // ── تقرير عطل المرّة السابقة ──
    static void showCrash(Activity a, String report, Runnable done) {
        TextView t = new TextView(a);
        t.setText(report);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setTextIsSelectable(true);
        t.setMaxLines(14);
        t.setVerticalScrollBarEnabled(true);
        t.setMovementMethod(new ScrollingMovementMethod());
        t.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), 0);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView intro = new TextView(a);
        intro.setText(R.string.crashIntro);
        intro.setPadding(dp(a, 20), dp(a, 12), dp(a, 20), dp(a, 4));
        box.addView(intro);
        box.addView(t);
        builder(a).setTitle(R.string.crashTitle).setView(box)
                .setPositiveButton(R.string.crashShare, (d, w) -> {
                    Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "Bassam crash report")
                            .putExtra(Intent.EXTRA_TEXT, report);
                    a.startActivity(Intent.createChooser(send, a.getString(R.string.crashShare)));
                    done.run();
                })
                .setNeutralButton(R.string.crashCopy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Bassam crash", report));
                    Toast.makeText(a, R.string.copied, Toast.LENGTH_SHORT).show();
                    done.run();
                })
                .setNegativeButton(R.string.later, (d, w) -> done.run())
                .setOnCancelListener(d -> done.run())
                .show();
    }
}
