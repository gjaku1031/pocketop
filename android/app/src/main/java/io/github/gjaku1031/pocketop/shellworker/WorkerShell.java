package io.github.gjaku1031.pocketop.shellworker;

import static io.github.gjaku1031.pocketop.door.ResidentShell.quote;

import io.github.gjaku1031.pocketop.door.ResidentShell;
import io.github.gjaku1031.pocketop.text.NotShown;

/** 일꾼 상주를 띄우고 내리는 셸 한 줄 ({@link ResidentShell}, ADR-0073). 안드로이드 API 를 쓰지 않는다 */
@NotShown("셸 명령")
final class WorkerShell {
    private static final ResidentShell SHELL = new ResidentShell(ShellWorkerMain.class, ShellWorkerMain.STATUS_HEAD);

    private WorkerShell() { }

    /**
     * 상주를 띄운다. 떴는지는 앱이 문에 물어 안다: 상태를 묻지 않고, 문을 열 때까지 1초만 쥐고 있는다.
     *
     * @param apk    지금 APK 경로
     * @param pkg       앱의 패키지 이름 (상주가 문 서명의 공개 키를 받을 곳, ADR-0074)
     * @param appUid    문이 받을 상대
     * @return 셸 한 줄
     */
    static String launch(String apk, String pkg, int appUid) {
        return SHELL.launch(apk, quote(apk) + " " + quote(pkg) + " " + appUid, 1);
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
    static String stop(String apk) { return SHELL.stop(apk); }
}
