package social.bassam.twa;

import android.app.Application;

/** يلتقط أيّ توقّف مفاجئ ويحفظ تفاصيله، فيعرضها التطبيق عند فتحه التالي ليُرسلها المستخدم. */
public class BassamApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
    }
}
