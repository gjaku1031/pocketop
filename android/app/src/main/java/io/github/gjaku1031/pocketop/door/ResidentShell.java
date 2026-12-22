package io.github.gjaku1031.pocketop.door;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 앱이 제 셸 권한(adb shell, ADR-0025)으로 폰에서 돌릴 상주 하나의 명령 줄과 그 답 읽기. 상주 셋(경주·입력·일꾼)이 같은 꼴을 쓴다:
 * {@code CLASSPATH=<APK> app_process /system/bin <main 클래스> <명령>}. APK 는 셸 uid 가 읽을 수 있고(scrcpy·Shizuku 와 같은 길), 따로 깔아 둘 파일이 없다.
 * 무엇을 인자로 줄지는 상주마다의 것({@code RaceShell}·{@code InputShell}·{@code WorkerShell})이 정한다. 안드로이드 API 를 쓰지 않는다.
 */
@NotShown("셸 명령과 상태 줄")
public final class ResidentShell {
    /** 상주의 진입점이 받는 명령: 상주로 돌기, 모두 내리기, 상태 한 줄 */
    public static final String RUN = "run", STOP = "stop", STATUS = "status";

    private final String mainClass, statusHead;

    /**
     * 상주 하나의 것을 만든다.
     *
     * @param main       상주의 진입점. 명령 줄에 이 이름이 남아 {@link Residents} 가 그것으로 상주를 찾는다
     * @param statusHead 진입점이 stop·status 에 내는 한 줄의 머리 (app_process 의 다른 출력과 가려 읽는다)
     */
    public ResidentShell(Class<?> main, String statusHead) {
        mainClass = main.getName();
        this.statusHead = statusHead;
    }

    private String main(String apk, String rest) { return "CLASSPATH=" + quote(apk) + " app_process /system/bin " + mainClass + " " + rest; }

    /**
     * 상주를 뒤로 띄우는 셸 한 줄 (이미 같은 것이 떠 있으면 새것이 물러난다). 그 사이 죽었으면 끝 코드를 낸다 ({@link EarlyExit}).
     * <ul>
     * <li>{@code &} 와 {@code /dev/null}: adb 연결이 끝나도 남게. 출력을 쥐고 있으면 adb shell 이 끝나지 않는다.</li>
     * <li>{@code trap '' HUP}: adbd 는 연결이 끊기면 셸에 SIGHUP 을 보낸다. 무시는 자식이 물려받는다. 세션 분리는 상주가 스스로 한다.</li>
     * <li>{@code sleep}: 상주가 뜨고(app_process ≈0.5초) 문을 열 때까지 연결을 쥐고 있는다.</li>
     * </ul>
     *
     * @param apk     지금 APK 경로
     * @param args    {@code run} 뒤의 인자. 글은 {@link #quote} 로 두른 것이어야 한다
     * @param seconds 쥐고 있을 동안 (초)
     * @return 셸 한 줄
     */
    public String launch(String apk, String args, int seconds) {
        return "trap '' HUP; " + main(apk, RUN + " " + args) + " </dev/null >/dev/null 2>&1" + EarlyExit.watch(seconds);
    }

    /**
     * 상주를 모두 내리는 셸 한 줄.
     *
     * @param apk 지금 APK 경로
     * @return 셸 한 줄
     */
    public String stop(String apk) { return main(apk, STOP); }

    /**
     * 상태 한 줄을 묻는 셸 한 줄.
     *
     * @param apk 지금 APK 경로
     * @return 셸 한 줄. 답은 {@link #statusLine} 이 읽는다
     */
    public String status(String apk) { return main(apk, STATUS); }

    /**
     * 셸 출력에서 상태 줄(머리 뒤)을 꺼낸다.
     *
     * @param out 셸 출력
     * @return 마지막 상태 줄, 없으면 null (app_process 가 못 떴다)
     */
    public String statusLine(String out) {
        String found = null;
        for (String line : out.split("\n")) {
            int i = line.indexOf(statusHead);
            if (i >= 0) found = line.substring(i + statusHead.length()).trim();
        }
        return found;
    }

    /**
     * 셸의 작은따옴표 글로 두른다 (APK 경로에는 ~·= 가 든다).
     *
     * @param s 아무 글
     * @return 셸이 한 낱말로 읽는 글
     */
    public static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }
}
