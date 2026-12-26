package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 기준 화면 명령: 상태·다시 걸기·페어링 시작 (페어링 코드는 폰 알림 답장).
 * 켜기·끄기는 설정 키 {@code pacesetter} 다 ({@code settings_set pacesetter on|off}). 페어링 코드는 지금처럼 Pocketop 알림의 '코드 입력'
 * 답장 칸으로 받는다 ({@code pacesetter.PairingReceiver}) — 명령을 거치지 않는다. 일은 {@code pacesetter.MonitorPacesetter} 가 한다.
 */
public final class PacesetterCommands {
    /** 기준 화면 일꾼. 운영은 MonitorPacesetter (메인 스레드) */
    public interface Port {
        /** @return 상태 여러 줄: 켬·끔, 상태와 안내, 자세한 까닭 */
        String status();
        /** 지금 다시 건다 */
        void apply();
        /** @return 걸기·페어링이 도는 중인가 (거는 중·adb 설치 중·코드 기다림) */
        boolean busy();
        /** @return 기준 화면이 지금 모니터로 걸려 있는가 */
        boolean applied();
        /** @return 마지막으로 시작한 페어링이 됐는가 (뒤이은 걸기가 안 됐어도 페어링은 됐다) */
        boolean paired();
        /**
         * 페어링을 시작한다: 코드 입력 알림을 띄우고 개발자 옵션을 연다.
         *
         * @return 시작하지 못하면 그 까닭 (사용자 글), 됐으면 null
         */
        String startPairing();
        /**
         * 무선 디버깅을 켜 달라는 알림을 띄운다 (누르면 개발자 옵션).
         *
         * @return 띄웠으면 true, 쓰지 않기로 했으면 띄우지 않고 false
         */
        boolean remindWireless();
    }

    private PacesetterCommands() { }

    /**
     * 기준 화면 명령을 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 기준 화면 일꾼
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("pacesetter_status", Texts.get(R.string.pace_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.pace_status_desc))
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("pacesetter_apply", Texts.get(R.string.pace_apply_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.pace_apply_desc))
                .body(call -> {
                    port.apply();
                    for (int i = 0; i < 80 && port.busy(); i++) Thread.sleep(500);
                    return port.applied() ? Reply.ok(port.status()) : Reply.fail(port.status());
                }));
        cs.add(Command.of("pacesetter_pair", Texts.get(R.string.pace_pair_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.pace_pair_desc))
                .task()
                .body(call -> {
                    String refused = port.startPairing();
                    if (refused != null) return Reply.fail(refused);
                    call.progress(Texts.get(R.string.pace_pair_waiting));
                    // 코드 입력·adb 설치·페어링 뒤의 걸기까지 (알림은 다시 넣을 수 있어 상한을 넉넉히)
                    for (int i = 0; i < 720 && port.busy(); i++) {
                        Thread.sleep(500);
                    }
                    return port.paired() ? Reply.ok(port.status()) : Reply.fail(port.status());
                }));
        cs.add(Command.of("pacesetter_wireless_remind", Texts.get(R.string.pace_remind_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.pace_remind_desc))
                .body(call -> {
                    if (!port.remindWireless()) return Reply.fail(Texts.get(R.string.pacer_not_used_text));
                    return Reply.ok(Texts.get(R.string.pace_reminded));
                }));
    }
}
