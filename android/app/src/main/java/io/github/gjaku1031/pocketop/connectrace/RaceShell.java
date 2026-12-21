package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * Pocketop 이 제 셸 권한(adb shell, ADR-0025)으로 폰에서 돌릴 명령 줄과, 디버그 명령·답 읽기. 안드로이드 API 를 쓰지 않는다.
 * <p>
 * 셋 다 {@code CLASSPATH=<Pocketop APK> app_process /system/bin <ConnectRaceMain> …} 이다: APK 는 셸 uid 가 읽을 수 있고
 * (scrcpy·Shizuku 와 같은 길), 따로 깔아 둘 파일이 없다.
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class RaceShell {
    static final int DEFAULT_POLL_US = 1_000;
    /** 목표 주사율과 폴링 간격의 범위 (0us = 쉬지 않고 묻는다: 시험용). 목표의 범위는 Pocketop 설정 monitorHz 의 커스텀 범위이기도 하다 */
    static final int MIN_HZ = ConnectRace.MIN_HZ, MAX_HZ = ConnectRace.MAX_HZ, MAX_POLL_US = 5_000;
    static final String USAGE = "on [목표Hz] [폴링us] | off | status";

    private RaceShell() { }

    private static String main(String apk, String rest) {
        return "CLASSPATH=" + quote(apk) + " app_process /system/bin " + ConnectRaceMain.class.getName() + " " + rest;
    }

    /**
     * 상주를 띄우고(이미 같은 것이 떠 있으면 새것이 물러난다) 상태 한 줄을 낸다.
     * <ul>
     * <li>{@code &} 와 {@code /dev/null}: adb 연결이 끝나도 남게. 출력을 쥐고 있으면 adb shell 이 끝나지 않는다.</li>
     * <li>{@code trap '' HUP}: adbd 는 연결이 끊기면 셸에 SIGHUP 을 보낸다. 무시는 자식이 물려받는다. 세션 분리는 상주가 스스로 한다.</li>
     * <li>끝 인자 epoch: 물러난 모니터 기억의 세대 (ADR-0075). 올리면 인자가 달라 새 상주가 옛것을 갈아 치우고, 지난 세대의 기억을 버린다.</li>
     * <li>{@code sleep 2}: 상주가 뜨고(app_process ≈0.5초) 예열을 마친 뒤에 상태를 묻는다.</li>
     * </ul>
     */
    static String launch(String apk, int hz, int pollUs, String pkg, int pocketopUid, int epoch) {
        // 비밀은 넘기지 않는다: 패키지 이름으로 앱의 공개 키를 받고, 상주는 제 키를 스스로 만든다 (ADR-0074). Pocketop uid 는 클립보드 문이 받을 상대
        return "trap '' HUP; " + main(apk, ConnectRaceMain.RUN + " " + hz + " " + pollUs + " " + quote(apk) + " " + quote(pkg) + " " + pocketopUid + " " + epoch)
                + " </dev/null >/dev/null 2>&1" + io.github.gjaku1031.pocketop.pacesetter.EarlyExit.watch(2) + "; " + status(apk);
    }

    static String stop(String apk) { return main(apk, ConnectRaceMain.STOP); }
    static String status(String apk) { return main(apk, ConnectRaceMain.STATUS); }

    /** 셸의 작은따옴표 글 (APK 경로에는 ~·= 가 든다) */
    static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }

    /** 셸 출력에서 상태 줄({@link ConnectRaceMain#STATUS_HEAD} 뒤)을 꺼낸다. 없으면 null (app_process 가 못 떴다) */
    static String statusLine(String out) {
        String found = null;
        for (String line : out.split("\n")) {
            int i = line.indexOf(ConnectRaceMain.STATUS_HEAD);
            if (i >= 0) found = line.substring(i + ConnectRaceMain.STATUS_HEAD.length()).trim();
        }
        return found;
    }

    /** 출력의 빈 줄이 아닌 마지막 n 줄 (상태 줄이 없을 때 까닭을 보이려고) */
    static String tail(String out, int n) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (String l : out.split("\n")) if (!l.trim().isEmpty()) lines.add(l.trim());
        return String.join(" · ", lines.subList(Math.max(0, lines.size() - n), lines.size()));
    }

    // ================= 디버그 명령 =================
    enum Kind { ON, OFF, STATUS }

    /** 읽은 명령. error 가 있으면 나머지는 뜻이 없다. hz 가 0 이면 목표를 주지 않았다 (Pocketop 설정의 것) */
    record Request(Kind kind, int hz, int pollUs, String error) {
        static Request bad(String error) { return new Request(null, 0, 0, error); }
    }

    /** {@code on [목표Hz] [폴링us]} · {@code off} · {@code status} (빈 값 = status) */
    static Request parse(String command) {
        String[] a = command.trim().split("\\s+");
        switch (a[0]) {
            case "": case "status": return new Request(Kind.STATUS, 0, 0, null);
            case "off": return new Request(Kind.OFF, 0, 0, null);
            case "on": {
                int hz = 0, poll = DEFAULT_POLL_US;
                try {
                    if (a.length > 1) hz = Integer.parseInt(a[1]);
                    if (a.length > 2) poll = Integer.parseInt(a[2]);
                } catch (NumberFormatException e) {
                    return Request.bad("쓰는 법: " + USAGE);
                }
                if (a.length > 3) return Request.bad("쓰는 법: " + USAGE);
                if (a.length > 1 && (hz < MIN_HZ || hz > MAX_HZ)) return Request.bad("모르는 값: 목표 " + hz + "Hz — " + MIN_HZ + "~" + MAX_HZ);
                if (poll < 0 || poll > MAX_POLL_US) return Request.bad("모르는 값: 폴링 " + poll + "us — 0~" + MAX_POLL_US);
                return new Request(Kind.ON, hz, poll, null);
            }
            default: return Request.bad("모르는 명령: " + a[0] + " (" + USAGE + ")");
        }
    }
}
