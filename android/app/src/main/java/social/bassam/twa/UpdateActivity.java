package social.bassam.twa;

import android.app.Activity;
import android.os.Bundle;

/** التحقق اليدوي من التحديثات، من اختصار التطبيق (ضغطة مطوّلة على الأيقونة). */
public class UpdateActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UpdateUi.manualCheck(this, this::finish);
    }
}
