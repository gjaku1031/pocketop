package io.github.gjaku1031.pocketop.capability;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 이 폰의 능력표. 메인 프로세스에 하나이고 처음 부를 때 한 번 검사한다. 앱이 볼 수 없는 것은 무선 디버깅에 붙었을 때
 * 셸이 한 번 답하고({@link #needsShell}), 그 답은 안드로이드가 갱신될 때까지 간직한다. 아무 스레드에서나 부른다.
 */
public final class Capabilities {
    static final String TAG = "PocketopCapability";
    private static final String PREFS = "pocketop-capability", BUILD = "build", SHELL = "shell", TOLD = "told";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static Capabilities instance;
    private static volatile VmAbility vm;

    /**
     * 우분투가 가상 머신에서 도는 판이라고 알린다. {@link #of} 를 처음 부르기 전에 한 번.
     *
     * @param v 이 폰의 가상 머신을 아는 것
     */
    public static void use(VmAbility v) { vm = v; }

    /** @return 우분투가 가상 머신에서 도는 판이면 true */
    static boolean inVm() { return vm != null; }

    /** @return 가상 머신에 줄 수 있는 메모리 한 줄. 가상 머신을 켤 수 없거나 가상 머신에서 돌지 않는 판이면 null */
    public static String vmMemory() {
        VmAbility v = vm;
        return v == null || v.verdict().no() ? null : v.memory();
    }

    /**
     * 프로세스에 하나인 것을 꺼낸다. 처음 부를 때 앱이 읽을 수 있는 것을 검사하고, 간직한 셸 답이 있으면 더한다.
     *
     * @param c 아무 Context. 그 앱 Context 만 쥔다
     * @return 늘 같은 것 (null 아님)
     */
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
        table = CapabilityTable.of(readings, vm == null ? null : vm.verdict());
        Log.i(TAG, "능력표: " + table + "\n" + report());
    }

    /**
     * 지금 능력표. 로컬 네트워크 권한은 사람이 폰 설정에서 바꿀 수 있어 부를 때마다 다시 본다.
     *
     * @return 능력마다의 판정 (null 아님)
     */
    public synchronized CapabilityTable table() {
        boolean local = LocalNetwork.allowed(app);
        if (local != readings.localNetwork()) read(readings.localNetwork(local));
        return table;
    }

    private synchronized void read(Readings r) {
        readings = r;
        table = CapabilityTable.of(r, vm == null ? null : vm.verdict());
    }

    /**
     * 이 폰에서 안 되면 그 까닭. 설정 키에서 능력으로는 설정 쪽이 바꾼다 ({@code PocketopSettings.needs}): 기반은 설정을 모른다.
     *
     * @param c 볼 능력, null 이면 기대는 능력이 없는 것
     * @return 안 되면 그 까닭, 되거나 모르거나 c 가 null 이면 null
     */
    public String unsupported(Capability c) {
        Verdict v = c == null ? null : table().get(c);
        if (c != null && v == null) return Texts.get(R.string.capability_why_in_vm);
        return v != null && v.no() ? v.why() : null;
    }

    /**
     * 표가 바뀌면(셸이 답했다) 부를 것을 단다. 떼는 길은 없다: 프로세스만큼 사는 쪽이 단다.
     *
     * @param r 바꾼 스레드(셸 답을 받은 뒷 스레드)에서 불린다
     */
    public void addObserver(Runnable r) { observers.add(r); }

    // ================= 셸 =================
    /**
     * 셸에 물어야 하는지.
     *
     * @return 이 안드로이드 빌드(Build.FINGERPRINT)에서 셸의 온전한 답을 아직 받지 못했으면 true
     */
    public boolean needsShell() { return !shellDone; }

    /**
     * 셸 권한으로 돌릴 검사 명령 ({@code connectrace.ConnectRace} 가 무선 디버깅에 붙었을 때 돌린다).
     *
     * @return sh 한 줄 (출력은 {@link #shellAnswered} 로)
     */
    public static String shellCommand() { return ShellAnswer.COMMAND; }

    /**
     * 셸이 답했다: 표를 고치고 관찰자를 부른다. 답이 모자라면 이번 표에는 쓰되 간직하지 않고 다음에 다시 묻는다.
     *
     * @param out {@link #shellCommand} 의 출력 (뒷 스레드에서 부른다)
     */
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
    /**
     * 기기와 능력표를 글로. 보고 로그 맨 위에 그대로 넣는다.
     *
     * @return 첫 줄은 제조사·모델·안드로이드 판·One UI·SoC·확인 여부, 그 뒤 능력마다 한 줄 (앱의 언어)
     */
    public String report() {
        StringBuilder sb = new StringBuilder();
        sb.append(Texts.get(R.string.capability_device)).append(": ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(')');
        String ui = oneUi();
        if (ui != null) sb.append(" · One UI ").append(ui);
        if (Api.android12()) sb.append(" · SoC ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL);
        sb.append(" · ").append(Texts.get(confirmed() ? R.string.capability_confirmed : R.string.capability_unconfirmed));
        sb.append('\n').append(table().text());
        String memory = vmMemory();
        return memory == null ? sb.toString() : sb.append(memory).append('\n').toString();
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

    /**
     * 실기로 확인한 기기인지 (PRD 13장의 지원 표 '확인됨'). 가상 머신 판으로 확인한 기기는 아직 없다.
     *
     * @return 모델 번호가 확인한 목록에 있으면 true
     */
    public static boolean confirmed() { return vm == null && CapabilityTable.confirmed(Build.MODEL); }

    /**
     * 확인 안 된 기기라고 알릴 차례인지. 한 번만 그렇다 (결정 6): true 를 돌려주며 이 모델을 알렸다고 적는다.
     *
     * @return 확인 안 된 기기이고 이 모델로 아직 알리지 않았으면 true
     */
    public boolean tellUnconfirmed() {
        if (confirmed() || Build.MODEL.equals(prefs.getString(TOLD, null))) return false;
        prefs.edit().putString(TOLD, Build.MODEL).apply();
        return true;
    }
}
