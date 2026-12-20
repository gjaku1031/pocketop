package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;

/** {@link KeyExpiry} 의 기기 쪽. 프로세스에 하나 */
public final class AndroidKeyExpiry {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static AndroidKeyExpiry instance;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다.
     *
     * @param c 아무 Context (앱 Context 로 바꿔 쥔다)
     * @return 늘 같은 것
     */
    public static synchronized AndroidKeyExpiry of(Context c) {
        if (instance == null) instance = new AndroidKeyExpiry(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private boolean started;

    private AndroidKeyExpiry(Context app) { this.app = app; }

    /** PocketopService 가 시작할 때 (메인 스레드, 여러 번 불러도 한 번) */
    public void start() {
        if (started) return;
        started = true;
        app.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KeyExpiry.SETTING), false, new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean self) { look("값이 바뀜"); }
        });
        MonitorPacesetter.of(app).onPaired(() -> look("페어링함"));
        look("Pocketop 시작");
    }

    /** '무선 디버깅 쓰기' 를 바꿨을 때 */
    public void useChanged() { look("무선 디버깅 쓰기"); }

    /**
     * 값을 보고 0 이 아니면 넣는다. 아무 스레드. 설정을 쓸 권한을 막 받았을 때도 부른다 ({@code ConnectRace}).
     *
     * @param why 왜 보는지 (로그에만)
     */
    public void look(@NotShown("로그") String why) {
        boolean granted = app.checkSelfPermission(SecureSettingsGrant.PERMISSION) == PackageManager.PERMISSION_GRANTED;
        try {
            String now = Settings.Global.getString(app.getContentResolver(), KeyExpiry.SETTING);
            if (!KeyExpiry.due(PocketopSettings.wirelessUse(app), AndroidWirelessReturn.paired(app), granted, now)) return;
            boolean ok = Settings.Global.putString(app.getContentResolver(), KeyExpiry.SETTING, KeyExpiry.NEVER);
            Log.i(MonitorPacesetter.TAG, why + ": adb 키가 풀리는 시간 " + (now == null ? "없음(7일)" : now + "ms") + " → 0 (안 풀림) " + (ok ? "넣음" : "넣지 못함"));
        } catch (SecurityException e) {
            // 읽지 못하면 넣지도 않는다: 값을 모른 채 넣으면 제가 낸 바뀜 소식에 또 넣기를 되풀이한다
            Log.w(MonitorPacesetter.TAG, why + ": adb 키가 풀리는 시간을 보거나 넣지 못함", e);
        }
    }
}
