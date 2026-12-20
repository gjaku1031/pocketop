package io.github.gjaku1031.pocketop.setup;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.capability.DexWatch;
import io.github.gjaku1031.pocketop.guest.GuestInstall;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 설치 가이드의 차례와 어디까지 갔는지 (#24·#26, ADR-0043·0044). 화면은 {@code GuideActivity} 다.
 * 우분투가 있으면 이미 쓰는 사람이다: 가이드가 저절로 뜨지 않는다. 그 우분투를 가이드가 깔던 중이면 끝까지 이어서 보인다.
 */
public final class Guide {
    /** 보이는 차례대로 */
    public enum Step {
        DEVICE,
        PERMISSIONS,
        UBUNTU,
        /** 삼성 DeX 가 있는 폰에서만 */
        DEX,
        WIRELESS,
        DESKTOP,
        EXTRAS
    }

    /** 적어 두는 곳. 없는 키는 null */
    interface Store {
        String get(String key);
        /** @param value null 이면 지운다 */
        void put(String key, String value);
    }

    /** 백업에 담지 않는다 ({@code BackupPrefs}): 다른 폰에서는 권한부터 다시다 */
    public static final String PREFS = "pocketop-guide";
    /** 없앤 추천 확장 단계의 이름: 그 판에서 거기까지 간 사람의 기록에 남아 있다 */
    static final String OLD_EXTENSIONS = "EXTENSIONS";
    /** 없앤 크래시 자동 보고 동의 단계의 이름 (0.6.0): 그 판에서 거기까지 간 사람의 기록에 남아 있다 */
    static final String OLD_CRASH_REPORT = "CRASH_REPORT";
    private static final String STEP = "step", DONE = "done", NOTICES = "notices", INSTALLING = "installing", METERED = "metered-";

    private final Store store;
    private final BooleanSupplier ubuntu, dex;

    /**
     * @param ubuntu 폰에 우분투가 있다. 망가져 띄울 수 없는 것도 있는 것이다 ({@link GuestInstall#replaces})
     * @param dex 이 폰에 삼성 DeX 가 있다
     */
    Guide(Store store, BooleanSupplier ubuntu, BooleanSupplier dex) {
        this.store = store;
        this.ubuntu = ubuntu;
        this.dex = dex;
    }

    public static Guide of(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new Guide(new Store() {
            @Override public String get(String key) { return p.getString(key, null); }
            @Override public void put(String key, String value) { p.edit().putString(key, value).apply(); }
        }, () -> GuestInstall.get(c).replaces(), () -> DexWatch.present(c));
    }

    /** 앱을 열 때 저절로 띄운다 */
    public boolean pending() { return store.get(DONE) == null && (store.get(INSTALLING) != null || !ubuntu.getAsBoolean()); }

    /**
     * 아직 알림 채널을 만들면 안 된다. targetSdk 28 앱은 첫 채널을 만드는 순간 안드로이드가 알림을 물어보므로,
     * 까닭을 보여 주는 권한 단계까지 미룬다
     */
    public boolean holdsNotices() { return store.get(NOTICES) == null && pending(); }

    public void releaseNotices() { store.put(NOTICES, "yes"); }

    // ================= 차례 =================
    /** 이 폰에서 보일 단계 */
    public List<Step> steps() {
        List<Step> out = new ArrayList<>();
        for (Step s : Step.values()) if (s != Step.DEX || dex.getAsBoolean()) out.add(s);
        return out;
    }

    /** 다음 단계. 마지막이면 null */
    public Step after(Step s) { return move(s, 1); }

    /** 앞 단계. 처음이면 null */
    public Step before(Step s) { return move(s, -1); }

    private Step move(Step s, int by) {
        List<Step> all = steps();
        int i = all.indexOf(s) + by;
        return i < 0 || i >= all.size() ? null : all.get(i);
    }

    /** 이어서 할 단계 */
    public Step step() {
        String saved = store.get(STEP);
        if (OLD_EXTENSIONS.equals(saved)) return Step.EXTRAS;   // 마켓을 없애기 전 판의 추천 확장 단계 (ADR-0069): 그다음 단계에서 잇는다
        if (OLD_CRASH_REPORT.equals(saved)) return Step.UBUNTU;   // 크래시 자동 보고를 없애기 전 판의 동의 단계: 그다음 단계에서 잇는다
        for (Step s : steps()) if (s.name().equals(saved)) return s;
        return steps().get(0);
    }

    public void at(Step s) { store.put(STEP, s.name()); }

    public void finish() { store.put(DONE, "yes"); }

    // ================= 우분투 단계 =================
    /** 가이드가 우분투를 깐다: 다 깔린 뒤에도 가이드가 남은 단계를 이어서 보인다 */
    public void installing() { store.put(INSTALLING, "yes"); }

    /** 백업에서 가져온다: 되면 이미 쓰던 사람이니 가이드가 다시 뜨지 않는다 */
    public void restoring() { store.put(INSTALLING, null); }

    /** 모바일 데이터로 받아도 된다고 한 번 답했다. 단계마다 따로다: 100 MB 를 허락한 것이 1 GB 를 허락한 것은 아니다 */
    public boolean meteredAgreed(Step s) { return store.get(METERED + s) != null; }

    public void agreeMetered(Step s) { store.put(METERED + s, "yes"); }

    /** 디버그 {@code debug guide reset}: 앱 데이터를 지우지 않고 처음부터 */
    public void reset() {
        for (String k : new String[]{STEP, DONE, NOTICES, INSTALLING}) store.put(k, null);
        for (Step s : Step.values()) store.put(METERED + s, null);
    }

    @Override public String toString() {
        return "step=" + step() + " pending=" + pending() + " holdsNotices=" + holdsNotices() + " installing=" + (store.get(INSTALLING) != null);
    }
}
