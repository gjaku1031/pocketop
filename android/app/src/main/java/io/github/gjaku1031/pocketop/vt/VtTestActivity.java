package io.github.gjaku1031.pocketop.vt;

import android.app.Activity;
import android.os.Bundle;

/** adb 로 실행하는 G1 자체 시험: am start -n io.github.gjaku1031.pocketop.avf/io.github.gjaku1031.pocketop.vt.VtTestActivity */
public class VtTestActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        VtSelfTest.run();
        finish();
    }
}
