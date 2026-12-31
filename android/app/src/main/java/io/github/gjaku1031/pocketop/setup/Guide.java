package io.github.gjaku1031.pocketop.setup;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.capability.DexWatch;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 설치 가이드의 차례와 어디까지 갔는지 (ADR-0043·0044). 화면은 {@code GuideActivity} 다.
 * 우분투가 있으면 이미 쓰는 사람이다: 가이드가 저절로 뜨지 않는다. 그 우분투를 가이드가 깔던 중이면 끝까지 이어서 보인다.
 */
public final class Guide {
    /** 지금 판에서 보이는 차례대로. 폰과 판마다의 차례는 {@link #steps} */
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
    private static final String STEP = "step", DONE = "done", NOTICES = "notices", INSTALLING = "installing", METERED = "metered-";

    private final Store store;
    private final BooleanSupplier ubuntu, dex;
    private final boolean inVm;

    /**
     * @param ubuntu 폰에 우분투가 있다. 망가져 띄울 수 없는 것도 있는 것이다 ({@link UbuntuSetup#replaces})
     * @param dex 이 폰에 삼성 DeX 가 있다
     * @param inVm 우분투가 가상 머신에서 도는 판이다 ({@link UbuntuSetup#inVm})
     */
    Guide(Store store, BooleanSupplier ubuntu, BooleanSupplier dex, boolean inVm) {
        this.store = store;
        this.ubuntu = ubuntu;
        this.dex = dex;
        this.inVm = inVm;
    }

    /**
     * 앱의 SharedPreferences({@link #PREFS})에 적는 가이드를 만든다. 가볍다: 부를 때마다 새로 만들어도 된다.
     *
     * @param c 아무 Context
     * @return 이 폰의 가이드 기록
     */
    public static Guide of(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new Guide(new Store() {
            @Override public String get(String key) { return p.getString(key, null); }
            @Override public void put(String key, String value) { p.edit().putString(key, value).apply(); }
        }, () -> UbuntuSetup.get(c).replaces(), () -> DexWatch.present(c), UbuntuSetup.get(c).inVm());
    }

    /**
     * 앱을 열 때 가이드를 저절로 띄울지 ({@code PocketopActivity} 가 묻는다).
     *
     * @return 마치지 않았고, 가이드가 우분투를 까는 중이거나 우분투가 없으면 true
     */
    public boolean pending() { return store.get(DONE) == null && (store.get(INSTALLING) != null || !ubuntu.getAsBoolean()); }

    /**
     * 아직 알림 채널을 만들면 안 된다. targetSdk 28 앱은 첫 채널을 만드는 순간 안드로이드가 알림을 물어보므로,
     * 까닭을 보여 주는 권한 단계까지 미룬다
     *
     * @return 채널을 아직 미뤄야 하면 true ({@link #releaseNotices} 전이고 가이드가 남았을 때)
     */
    public boolean holdsNotices() { return store.get(NOTICES) == null && pending(); }

    /** 이제 알림 채널을 만들어도 된다고 적는다: 권한 단계에서 알림을 물었거나 가이드를 건너뛰고 홈으로 갈 때 */
    public void releaseNotices() { store.put(NOTICES, "yes"); }

    // ================= 차례 =================
    /**
     * 이 폰에서 보일 단계.
     *
     * @return 보이는 차례대로. DeX 가 없는 폰에서는 {@link Step#DEX} 를 뺀다 (비지 않음). 우분투가 가상 머신에서 도는 판은 켤 권한을 무선 디버깅으로
     *         받으므로 우분투가 맨 뒤이고, 데스크탑까지 한 번에 깔므로 {@link Step#DESKTOP} 이 없다
     */
    public List<Step> steps() {
        List<Step> out = new ArrayList<>(inVm ? List.of(Step.DEVICE, Step.PERMISSIONS, Step.DEX, Step.WIRELESS, Step.UBUNTU, Step.EXTRAS) : List.of(Step.values()));
        if (!dex.getAsBoolean()) out.remove(Step.DEX);
        return out;
    }

    /**
     * 다음 단계.
     *
     * @param s 지금 단계
     * @return 그다음 단계. 마지막이거나 이 폰에 없는 단계면 null
     */
    public Step after(Step s) { return move(s, 1); }

    /**
     * 앞 단계.
     *
     * @param s 지금 단계
     * @return 그 앞 단계. 처음이면 null
     */
    public Step before(Step s) { return move(s, -1); }

    private Step move(Step s, int by) {
        List<Step> all = steps();
        int i = all.indexOf(s) + by;
        return i < 0 || i >= all.size() ? null : all.get(i);
    }

    /**
     * 이어서 할 단계: 적어 둔 단계, 없앤 단계면 그다음 단계.
     *
     * @return 이어서 보일 단계. 적은 것이 없거나 이 폰에 없는 단계면 첫 단계
     */
    public Step step() {
        String saved = store.get(STEP);
        for (Step s : steps()) if (s.name().equals(saved)) return s;
        return steps().get(0);
    }

    /**
     * 그 단계까지 왔다고 적는다: 앱을 다시 열면 거기서 잇는다.
     *
     * @param s 지금 보이는 단계
     */
    public void at(Step s) { store.put(STEP, s.name()); }

    /** 가이드를 마쳤다고 적는다: 다시는 저절로 뜨지 않는다 ({@link #reset} 전까지) */
    public void finish() { store.put(DONE, "yes"); }

    // ================= 우분투 단계 =================
    /** 가이드가 우분투를 깐다: 다 깔린 뒤에도 가이드가 남은 단계를 이어서 보인다 */
    public void installing() { store.put(INSTALLING, "yes"); }

    /** 백업에서 가져온다: 되면 이미 쓰던 사람이니 가이드가 다시 뜨지 않는다 */
    public void restoring() { store.put(INSTALLING, null); }

    /**
     * 모바일 데이터로 받아도 된다고 한 번 답했는지. 단계마다 따로다: 100 MB 를 허락한 것이 1 GB 를 허락한 것은 아니다.
     *
     * @param s 받으려는 단계 (우분투·데스크탑 등)
     * @return 그 단계에서 허락했으면 true
     */
    public boolean meteredAgreed(Step s) { return store.get(METERED + s) != null; }

    /**
     * 그 단계에서 모바일 데이터로 받아도 된다고 적는다.
     *
     * @param s 허락한 단계
     */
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
