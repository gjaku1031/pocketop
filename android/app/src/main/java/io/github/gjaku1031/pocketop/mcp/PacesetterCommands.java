package io.github.gjaku1031.pocketop.mcp;

/**
 * 기준 화면 명령 (#301 기능 표 "기준 화면 상태·다시 걸기·켜기/끄기 → MCP / 페어링 코드는 폰 알림 답장").
 * 켜기·끄기는 설정 키 {@code pacesetter} 다 ({@code settings_set pacesetter on|off}). 페어링 코드는 지금처럼 Deck 알림의 '코드 입력'
 * 답장 칸으로 받는다 ({@code pacesetter.PairingReceiver}) — MCP 를 거치지 않는다. 일은 {@code pacesetter.MonitorPacesetter} 가 한다.
 */
public final class PacesetterCommands {
    /** 기준 화면 일꾼. 운영은 MonitorPacesetter (메인 스레드) */
    public interface Port {
        /** 상태 여러 줄: 켬·끔, 상태와 안내, 자세한 까닭 */
        String status();
        /** 지금 다시 건다 */
        void apply();
        /** 걸기·페어링이 도는 중인지 (거는 중·adb 설치 중·코드 기다림) */
        boolean busy();
        /** 페어링을 시작한다: 코드 입력 알림을 띄우고 개발자 옵션을 연다. 시작하지 못하면 그 까닭, 됐으면 null */
        String startPairing();
        /** 무선 디버깅을 켜 달라는 알림을 띄운다 (누르면 개발자 옵션) */
        void remindWireless();
    }

    private PacesetterCommands() { }

    public static void add(Commands cs, Port port) {
        cs.add(Command.of("pacesetter_status", "기준 화면 상태")
                .desc("기준 화면(안드로이드가 박자를 맞추는 화면)이 모니터인지, 아니면 왜 아닌지와 할 일. 켜기·끄기는 settings_set pacesetter on|off.")
                .readOnly()
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("pacesetter_apply", "기준 화면 다시 걸기")
                .desc("기준 화면을 모니터로 지금 다시 건다 (모니터를 꽂을 때마다 저절로 걸지만 실패했을 때). 결과 상태를 돌려준다.")
                .body(call -> {
                    port.apply();
                    for (int i = 0; i < 80 && port.busy(); i++) Thread.sleep(500);
                    return Reply.ok(port.status());
                }));
        cs.add(Command.of("pacesetter_pair", "무선 디버깅 페어링")
                .desc("Pocketop 을 이 폰의 무선 디버깅에 페어링한다 (기준 화면을 걸려면 한 번 필요). 폰에 '코드 입력' 알림이 뜨고 개발자 옵션이 열린다: "
                        + "사용자가 무선 디버깅 > '페어링 코드로 기기 페어링' 을 연 채로 그 알림의 답장 칸에 6자리 코드를 넣는다. 코드는 여기 인자로 받지 않는다.")
                .task()
                .body(call -> {
                    String refused = port.startPairing();
                    if (refused != null) return Reply.fail(refused);
                    call.progress("폰 알림 '코드 입력' 에 페어링 코드 6자리를 기다려요");
                    // 코드 입력·adb 설치·페어링 뒤의 걸기까지 (알림은 다시 넣을 수 있어 상한을 넉넉히)
                    for (int i = 0; i < 720 && port.busy(); i++) {
                        if (call.cancelled()) return Reply.fail("기다리기를 그만뒀어요. 알림에 코드를 넣으면 페어링은 이어져요");
                        Thread.sleep(500);
                    }
                    return Reply.ok(port.status());
                }));
        cs.add(Command.of("pacesetter_wireless_remind", "무선 디버깅 켜기 알림")
                .desc("폰에 '무선 디버깅을 켜 주세요' 알림을 띄운다 (폰을 다시 켜면 무선 디버깅이 꺼진다). 사용자가 알림을 눌러 개발자 옵션에서 켜면 바로 다시 건다.")
                .body(call -> {
                    port.remindWireless();
                    return Reply.ok("폰에 알림을 띄웠어요. 사용자가 눌러 무선 디버깅을 켜면 기준 화면을 바로 다시 걸어요");
                }));
    }
}
