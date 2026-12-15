package io.github.gjaku1031.pocketop.capability;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 이 폰의 능력표 (#20). 메인 프로세스에 하나이고 처음 부를 때 한 번 검사한다. 앱이 볼 수 없는 것은 무선 디버깅에 붙었을 때
 * 셸이 한 번 답하고({@link #needsShell}), 그 답은 안드로이드가 갱신될 때까지 간직한다. 아무 스레드에서나 부른다.
 */
public final class Capabilities {
    static final String TAG = "PocketopCapability";
    private static final String PREFS = "pocketop-capability", BUILD = "build", SHELL = "shell", TOLD = "told";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static Capabilities instance;

    public static synchronized Capabilities of(Context c) {
        if (instance == null) instance = new Capabilities(c.getApplicationContext());
        return instance;
    }

    private final SharedPreferences prefs;
    private final Context app;
    /** 앱이 읽은 것에 셸이 답한 것을 더한 것 */
    private Readings readings;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private CapabilityTable table;
    private volatile boolean shellDone;

    private Capabilities(Context app) {
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.app = app;
        String saved = Build.FINGERPRINT.equals(prefs.getString(BUILD, null)) ? prefs.getString(SHELL, null) : null;
        shellDone = saved != null;
        Readings read = AndroidReadings.read(app);
        readings = saved == null ? read : read.with(ShellAnswer.parse(saved));
        table = CapabilityTable.of(readings);
        Log.i(TAG, "능력표: " + table + "\n" + report());
    }

    public synchronized CapabilityTable table() {
        boolean local = LocalNetwork.allowed(app);
        if (local != readings.localNetwork()) read(readings.localNetwork(local));
        return table;
    }

    private synchronized void read(Readings r) {
        readings = r;
        table = CapabilityTable.of(r);
    }

    /** 이 폰에서 안 되면 그 까닭, 되거나 모르면 null */
    public String unsupported(String setting) {
        Capability c = Capability.ofSetting(setting);
        Verdict v = c == null ? null : table().get(c);
        return v != null && v.no() ? v.why() : null;
    }

    /** 표가 바뀌면 (셸이 답했다) 바꾼 스레드에서 부른다 */
    public void addObserver(Runnable r) { observers.add(r); }

    // ================= 셸 =================
    /** 이 안드로이드 빌드에서 셸에 아직 묻지 않았다 */
    public boolean needsShell() { return !shellDone; }

    public static String shellCommand() { return ShellAnswer.COMMAND; }

    /** {@link #shellCommand} 의 출력. 답이 모자라면 간직하지 않고 다음에 다시 묻는다 */
    public void shellAnswered(String out) {
        ShellAnswer a = ShellAnswer.parse(out);
        if (a.complete()) {
            prefs.edit().putString(BUILD, Build.FINGERPRINT).putString(SHELL, a.save()).apply();
            shellDone = true;
        }
        synchronized (this) { read(readings.with(a)); }
        Log.i(TAG, "셸이 본 능력 " + a + " → " + table() + "\n" + table().text());
        for (Runnable r : observers) r.run();
    }

    // ================= 보이기 =================
    /** 기기와 능력표. 보고 로그 맨 위에 그대로 넣는다 */
    public String report() {
        StringBuilder sb = new StringBuilder();
        sb.append(Texts.get(R.string.capability_device)).append(": ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(')');
        String ui = oneUi();
        if (ui != null) sb.append(" · One UI ").append(ui);
        if (Api.android12()) sb.append(" · SoC ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL);
        sb.append(" · ").append(Texts.get(confirmed() ? R.string.capability_confirmed : R.string.capability_unconfirmed));
        return sb.append('\n').append(table().text()).toString();
    }

    /** {@link #device} 가운데 바로 아는 것 */
    public static Map<String, Object> phone() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("manufacturer", Build.MANUFACTURER);
        d.put("model", Build.MODEL);
        d.put("android", Build.VERSION.RELEASE);
        d.put("sdk", Build.VERSION.SDK_INT);
        return d;
    }

    /** 크래시 보고의 device 칸 (docs/report-api.md). 모르는 것은 null */
    public Map<String, Object> device() {
        Map<String, Object> d = phone();
        d.put("one_ui", oneUi());
        d.put("soc", Api.android12() ? Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL : null);
        String gpu = GpuName.read();
        d.put("gpu", gpu.isEmpty() ? null : gpu);
        d.put("capabilities", table().text());
        return d;
    }

    /** 삼성이 {@code Build.VERSION} 에 더한 값: 140100 = 5.1 */
    private static String oneUi() {
        try {
            int v = Build.VERSION.class.getDeclaredField("SEM_PLATFORM_INT").getInt(null) - 90000;
            return v < 0 ? null : v / 10000 + "." + v % 10000 / 100;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** 실기로 확인한 기기인가 */
    public static boolean confirmed() { return CapabilityTable.confirmed(Build.MODEL); }

    /** 확인 안 된 기기라고 알릴 차례면 true. 한 번만 그렇다 (결정 6) */
    public boolean tellUnconfirmed() {
        if (confirmed() || Build.MODEL.equals(prefs.getString(TOLD, null))) return false;
        prefs.edit().putString(TOLD, Build.MODEL).apply();
        return true;
    }
}
