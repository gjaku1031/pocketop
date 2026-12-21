package io.github.gjaku1031.pocketop.shellworker;

import io.github.gjaku1031.pocketop.pacesetter.EarlyExit;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 앱이 제 셸 권한(adb shell, ADR-0025)으로 폰에서 돌릴 일꾼 상주의 명령 줄 (ADR-0073). 다른 상주의 것({@code connectrace.RaceShell},
 * {@code shellinput.InputShell})과 같은 꼴이다. 안드로이드 API 를 쓰지 않는다.
 */
@NotShown("셸 명령")
final class WorkerShell {
    private WorkerShell() { }

    private static String main(String apk, String rest) {
        return "CLASSPATH=" + quote(apk) + " app_process /system/bin " + ShellWorkerMain.class.getName() + " " + rest;
    }

    /**
     * 상주를 띄운다 (같은 것이 이미 떠 있으면 새것이 물러난다). 셸은 상주를 기다리지 않는다: 떴는지는 앱이 문에 물어 안다.
     * {@code trap '' HUP}·{@code &}·{@code /dev/null} 은 adb 연결이 끝나도 남게 하는 것이다 (다른 상주와 같다).
     * {@code sleep 1} 은 상주가 뜨고(app_process ≈0.5초) 문을 열 때까지 연결을 쥐고 있으려는 것이다. 그 사이 죽었으면 끝 코드를 낸다 ({@link EarlyExit}).
     *
     * @param apk    지금 APK 경로
     * @param pkg       앱의 패키지 이름 (상주가 문 서명의 공개 키를 받을 곳, ADR-0074)
     * @param appUid    문이 받을 상대
     * @return 셸 한 줄
     */
    static String launch(String apk, String pkg, int appUid) {
        return "trap '' HUP; " + main(apk, ShellWorkerMain.RUN + " " + quote(apk) + " " + quote(pkg) + " " + appUid)
                + " </dev/null >/dev/null 2>&1" + EarlyExit.watch(1);
    }

    /**
     * {@link #launch(String, String, int)} 와 같되, 멈춘 상주를 갈아 치울 때는 먼저 모두 내린다. 같은 인자의 새 상주는 떠 있는 것을 쌍둥이로 보고 물러나기 때문이다.
     *
     * @param replace 떠 있는 상주가 답하지 않는다 (먼저 내린다)
     * @param apk     지금 APK 경로
     * @param pkg       앱의 패키지 이름
     * @param appUid    문이 받을 상대
     * @return 셸 한 줄
     */
    static String launch(boolean replace, String apk, String pkg, int appUid) {
        return replace ? stop(apk) + "; " + launch(apk, pkg, appUid) : launch(apk, pkg, appUid);
    }

    /**
     * @param apk 지금 APK 경로
     * @return 상주를 모두 내리는 셸 한 줄
     */
    static String stop(String apk) { return main(apk, ShellWorkerMain.STOP); }

    /** 셸의 작은따옴표 글 (APK 경로에는 ~·= 가 든다) */
    static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }
}
