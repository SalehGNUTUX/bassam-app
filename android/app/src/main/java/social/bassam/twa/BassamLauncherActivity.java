package social.bassam.twa;

import com.google.androidbrowserhelper.trusted.LauncherActivity;

/**
 * شاشة التشغيل: قبل فتح بسّام تعرض (إن وُجد) تقرير عطل المرّة السابقة، ثم إصداراً جديداً متاحاً،
 * وإلّا تفتح الموقع فوراً وتتحقّق من التحديثات في الخلفية.
 */
public class BassamLauncherActivity extends LauncherActivity {

    @Override
    protected boolean shouldLaunchImmediately() {
        String crash = CrashLog.take(this);
        if (crash != null) {
            UpdateUi.showCrash(this, crash, () -> { if (offerUpdate()) go(); });
            return false;
        }
        return offerUpdate();
    }

    /** true: لا شيء يُعرض، افتح الموقع الآن. */
    private boolean offerUpdate() {
        Updater.Info info = Updater.autoEnabled(this) ? Updater.pending(this) : null;
        if (info != null) {
            UpdateUi.offer(this, info, this::go);
            return false;
        }
        Updater.checkInBackground(this);
        return true;
    }

    private void go() {
        if (!isFinishing() && !isDestroyed()) launchTwa();
    }
}
