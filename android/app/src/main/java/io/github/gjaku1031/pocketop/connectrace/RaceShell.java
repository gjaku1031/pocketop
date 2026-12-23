package io.github.gjaku1031.pocketop.connectrace;

import static io.github.gjaku1031.pocketop.door.ResidentShell.quote;

import io.github.gjaku1031.pocketop.door.ResidentShell;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 경주 상주를 띄우고 내리는 셸 한 줄({@link ResidentShell})과 디버그 명령 읽기. 안드로이드 API 를 쓰지 않는다.
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
final class RaceShell {
    static final int DEFAULT_POLL_US = 1_000;
    /** 목표 주사율과 폴링 간격의 범위 (0us = 쉬지 않고 묻는다: 시험용). 목표의 범위는 Pocketop 설정 monitorHz 의 커스텀 범위이기도 하다 */
    static final int MIN_HZ = ConnectRace.MIN_HZ, MAX_HZ = ConnectRace.MAX_HZ, MAX_POLL_US = 5_000;
    static final String USAGE = "on [목표Hz] [폴링us] | off | status";

    private static final ResidentShell SHELL = new ResidentShell(ConnectRaceMain.class, ConnectRaceMain.STATUS_HEAD);

    private RaceShell() { }

    /**
     * 상주를 띄우고 상태 한 줄을 낸다. 2초는 상주가 뜨고 예열을 마칠 때까지다.
     * 끝 인자 epoch 는 물러난 모니터 기억의 세대 (ADR-0075): 올리면 인자가 달라 새 상주가 옛것을 갈아 치우고, 지난 세대의 기억을 버린다.
     */
    static String launch(String apk, int hz, int pollUs, String pkg, int pocketopUid, int epoch) {
        // 비밀은 넘기지 않는다: 패키지 이름으로 앱의 공개 키를 받고, 상주는 제 키를 스스로 만든다 (ADR-0074). Pocketop uid 는 클립보드 문이 받을 상대
        return SHELL.launch(apk, hz + " " + pollUs + " " + quote(apk) + " " + quote(pkg) + " " + pocketopUid + " " + epoch, 2) + "; " + status(apk);
    }

    static String stop(String apk) { return SHELL.stop(apk); }
    static String status(String apk) { return SHELL.status(apk); }

    /** 셸 출력의 상태 줄, 없으면 null */
    static String statusLine(String out) { return SHELL.statusLine(out); }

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
