package io.github.gjaku1031.pocketop.shellinput;

import static io.github.gjaku1031.pocketop.door.ResidentShell.quote;

import io.github.gjaku1031.pocketop.door.ResidentShell;
import io.github.gjaku1031.pocketop.text.NotShown;

/** 입력 상주를 띄우고 내리는 셸 한 줄 ({@link ResidentShell}, ADR-0037). 안드로이드 API 를 쓰지 않는다 */
@NotShown("셸 명령과 디버그 인텐트의 답")
final class InputShell {
    private static final ResidentShell SHELL = new ResidentShell(ShellInputMain.class, ShellInputMain.STATUS_HEAD);

    private InputShell() { }

    /**
     * 상주를 띄우고 상태 한 줄을 낸다. 2초는 상주가 뜨고 문을 열 때까지다.
     * 비밀은 넘기지 않는다: 상주는 패키지 이름으로 앱의 공개 키를 받고, 제 키는 스스로 만든다 (ADR-0074)
     */
    static String launch(String apk, String pkg, int appUid) {
        return SHELL.launch(apk, quote(apk) + " " + quote(pkg) + " " + appUid, 2) + "; " + status(apk);
    }

    static String stop(String apk) { return SHELL.stop(apk); }
    static String status(String apk) { return SHELL.status(apk); }

    /** 셸 출력의 상태 줄이 상주가 떠 있다고 하나 */
    static boolean running(String out) {
        String line = statusLine(out);
        return line != null && line.startsWith(ShellInputMain.RUNNING);
    }

    /** 셸 출력의 상태 줄, 없으면 null */
    static String statusLine(String out) { return SHELL.statusLine(out); }
}
