package io.github.gjaku1031.pocketop.shellinput;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 앱이 제 셸 권한(adb shell, ADR-0025)으로 폰에서 돌릴 입력 상주의 명령 줄 (ADR-0037). 안드로이드 API 를 쓰지 않는다.
 * 연결 순간 경주의 것({@code connectrace.RaceShell})과 같은 꼴이다: {@code CLASSPATH=<APK> app_process /system/bin <ShellInputMain> …}.
 */
@NotShown("셸 명령과 디버그 인텐트의 답")
final class InputShell {
    private InputShell() { }

    private static String main(String apk, String rest) {
        return "CLASSPATH=" + quote(apk) + " app_process /system/bin " + ShellInputMain.class.getName() + " " + rest;
    }

    /**
     * 상주를 띄우고(이미 같은 것이 떠 있으면 새것이 물러난다) 상태 한 줄을 낸다.
     * <ul>
     * <li>{@code &} 와 {@code /dev/null}: adb 연결이 끝나도 남게. 출력을 쥐고 있으면 adb shell 이 끝나지 않는다.</li>
     * <li>{@code trap '' HUP}: adbd 는 연결이 끊기면 셸에 SIGHUP 을 보낸다. 무시는 자식이 물려받는다. 세션 분리는 상주가 스스로 한다.</li>
     * <li>{@code sleep 2}: 상주가 뜨고(app_process ≈0.5초) 문을 연 뒤에 상태를 묻는다.</li>
     * </ul>
     * 앱의 서명 키는 넘기지 않는다: 상주는 패키지 이름으로 공개 키를 앱에게서 받는다 (ADR-0074). 문 토큰은 문이 앱에게 제 증명을 하는 데만 쓴다
     * (명령 줄에 남는다: 남의 프로세스의 명령 줄은 셸만 읽는다)
     */
    static String launch(String apk, String pkg, String doorToken, int appUid) {
        return "trap '' HUP; " + main(apk, ShellInputMain.RUN + " " + quote(apk) + " " + quote(pkg) + " " + quote(doorToken) + " " + appUid)
                + " </dev/null >/dev/null 2>&1 & sleep 2; " + status(apk);
    }

    static String stop(String apk) { return main(apk, ShellInputMain.STOP); }
    static String status(String apk) { return main(apk, ShellInputMain.STATUS); }

    /** 셸의 작은따옴표 글 (APK 경로에는 ~·= 가 든다) */
    static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    /** 셸 출력의 상태 줄이 상주가 떠 있다고 하나 */
    static boolean running(String out) {
        String line = statusLine(out);
        return line != null && line.startsWith(ShellInputMain.RUNNING);
    }

    /** 셸 출력에서 상태 줄({@link ShellInputMain#STATUS_HEAD} 뒤)을 꺼낸다. 없으면 null (app_process 가 못 떴다) */
    static String statusLine(String out) {
        String found = null;
        for (String line : out.split("\n")) {
            int i = line.indexOf(ShellInputMain.STATUS_HEAD);
            if (i >= 0) found = line.substring(i + ShellInputMain.STATUS_HEAD.length()).trim();
        }
        return found;
    }
}
