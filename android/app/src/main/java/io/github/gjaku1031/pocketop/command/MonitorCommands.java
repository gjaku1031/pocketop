package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.List;

/**
 * 모니터와 폰 홈의 동작 명령 (ADR-0070 결정 2 "모든 기능은 명령으로"): 데스크톱·게임 스트리밍·폰 터미널 열고 닫기, 폰을 둘째 화면으로, 마우스·키보드 잡기,
 * Pocketop 종료, 홈 타일 보기·누르기, 모니터 상태. 폰 화면의 타일이 부르는 것과 같은 기능을 부른다 (구현은 앱의 {@link Port}).
 * 등급은 읽기가 늘, 나머지는 개발자 옵션이다. 안드로이드 API 를 쓰지 않는다 (MonitorCommandsTest).
 */
public final class MonitorCommands {
    /** 폰 화면과 세션. 운영은 {@code ScreenFeatures}. 할 수 없으면 그 이유(앱의 언어)를, 됐으면 null 이나 결과 한 줄을 돌려준다 */
    public interface Port {
        /**
         * 모니터에 우분투 데스크톱을 띄운다 (홈의 '우분투 데스크톱' 타일과 같은 길). 꺼 둔 데스크톱은 다시 띄운다.
         * @return 할 수 없는 이유. 됐으면 null
         */
        String openDesktop();
        /** @return 데스크톱을 끈다 (데스크톱 페이지의 '데스크톱 끄기' 타일). 할 수 없는 이유, 됐으면 null */
        String closeDesktop();
        /**
         * 모니터를 게임 스트리밍으로 바꾸고 고른 PC 에 연결한다 (게임 스트리밍 페이지의 '연결').
         * @param pc PC 의 이름·uuid·주소. 빈 글이면 마지막으로 고른 PC
         * @return 할 수 없는 이유. 됐으면 null
         */
        String openStream(String pc);
        /** @return 스트리밍 연결을 끊는다 (게임 스트리밍 페이지의 '연결 끊기'). 할 수 없는 이유, 됐으면 null */
        String closeStream();
        /** @return 폰 터미널을 연다 (홈의 '폰 터미널' 타일). 할 수 없는 이유, 됐으면 null */
        String openTerminal();
        /** @return 폰 터미널을 닫는다 (터미널의 뒤로). 셸은 그대로 돈다. 할 수 없는 이유, 됐으면 null */
        String closeTerminal();
        /**
         * 폰 화면을 데스크톱의 둘째 화면으로 쓰기 시작한다 (홈의 '폰을 둘째 화면으로' 타일).
         * @param restart 처음 켤 때 데스크톱을 다시 열어도 된다 (열린 프로그램이 닫힌다)
         * @return 할 수 없는 이유. 됐으면 null
         */
        String secondScreenOn(boolean restart);
        /** @return 폰 화면을 돌려받는다. 할 수 없는 이유, 됐으면 null */
        String secondScreenOff();
        /** @return 둘째 화면의 상태 한 줄 */
        String secondScreen();
        /**
         * 마우스나 키보드 잡기를 바꾼다 (데스크톱 페이지의 마우스·키보드 타일).
         * @param keyboard true 면 키보드, 아니면 마우스
         * @param on       켤지 끌지. null 이면 뒤집는다
         * @return 할 수 없는 이유. 됐으면 null
         */
        String capture(boolean keyboard, Boolean on);
        /** @return 잡기 상태 한 줄 (마우스·키보드) */
        String captureState();
        /** @return Pocketop 을 조금 뒤에 끈다 (홈의 '종료' 타일). 할 수 없는 이유, 예약했으면 null */
        String quit();
        /** @return 폰 화면의 타일들 (홈과 데스크톱 페이지): 줄마다 {id, 이름, 부제(없으면 빈 글), 켜짐 "on"/"off"}. 화면이 없으면 빈 목록 */
        List<String[]> tiles();
        /**
         * 타일을 누른다: 폰 화면에서 그 타일을 손가락으로 누른 것과 같다.
         * @param id {@link #tiles} 의 id (즐겨찾기 타일은 {@code fav:번호})
         * @return 할 수 없는 이유. 됐으면 null
         */
        String press(String id);
        /** @return 모니터 상태 (이름·해상도·주사율·연결 상태, 물러난 주사율, 여러 줄) */
        String monitor();
        /** @return 모니터가 버티지 못해 낮춘 주사율을 다음 연결부터 다시 건다 (ADR-0075). 할 수 없는 이유, 됐으면 null */
        String retryRate();
        /**
         * 폰 화면만 끄거나 켠다. 모니터는 그대로다. 끌 때는 셸 상주의 답까지 기다린다.
         * @param on 켠다
         * @return 할 수 없는 이유. 됐으면 null
         */
        String phoneScreen(boolean on);
        /** @return 폰 화면의 상태와 저절로 끄기 (여러 줄) */
        String phoneScreenState();
    }

    private MonitorCommands() { }

    /**
     * 모니터 화면 명령(데스크탑·스트리밍·터미널 열기, 잡기 …)을 넣는다.
     *
     * @param cs   채울 명령 코어
     * @param port 폰 화면과 세션 (문서를 만들 때는 null)
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("desktop_open", Texts.get(R.string.cmd_desktop_open_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_desktop_open_desc))
                .body(call -> done(port.openDesktop(), R.string.cmd_desktop_opened)));
        cs.add(Command.of("desktop_close", Texts.get(R.string.cmd_desktop_close_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_desktop_close_desc))
                .body(call -> {
                    String why = port.closeDesktop();
                    return done(why != null ? why : stillOpen(), R.string.cmd_desktop_closed);
                }));
        cs.add(Command.of("stream_open", Texts.get(R.string.cmd_stream_open_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_stream_open_desc))
                .optStr("pc", Texts.get(R.string.cmd_stream_open_pc))
                .body(call -> done(port.openStream(call.str("pc")), R.string.cmd_stream_opened)));
        cs.add(Command.of("stream_close", Texts.get(R.string.cmd_stream_close_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_stream_close_desc))
                .body(call -> done(port.closeStream(), R.string.cmd_stream_closed)));
        cs.add(Command.of("terminal_open", Texts.get(R.string.cmd_terminal_open_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_terminal_open_desc))
                .body(call -> done(port.openTerminal(), R.string.cmd_terminal_opened)));
        cs.add(Command.of("terminal_close", Texts.get(R.string.cmd_terminal_close_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_terminal_close_desc))
                .body(call -> done(port.closeTerminal(), R.string.cmd_terminal_closed)));
        cs.add(Command.of("second_screen_on", Texts.get(R.string.cmd_second_on_title)).grade(Grade.DEVELOPER).cli("second-screen on")
                .desc(Texts.get(R.string.cmd_second_on_desc))
                .optFlag("restart", Texts.get(R.string.cmd_second_restart_arg))
                .body(call -> done(port.secondScreenOn(call.bool("restart", false)), R.string.cmd_second_on)));
        cs.add(Command.of("second_screen_off", Texts.get(R.string.cmd_second_off_title)).fromServer().grade(Grade.DEVELOPER).cli("second-screen off")
                .desc(Texts.get(R.string.cmd_second_off_desc))
                .body(call -> done(port.secondScreenOff(), R.string.cmd_second_off)));
        cs.add(Command.of("second_screen_status", Texts.get(R.string.cmd_second_status_title)).fromServer().grade(Grade.ALWAYS).cli("second-screen status")
                .desc(Texts.get(R.string.cmd_second_status_desc))
                .body(call -> Reply.ok(port.secondScreen())));
        cs.add(Command.of("capture_status", Texts.get(R.string.cmd_capture_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_capture_status_desc))
                .body(call -> Reply.ok(port.captureState())));
        for (boolean keyboard : new boolean[]{false, true}) {
            cs.add(Command.of(keyboard ? "capture_keyboard" : "capture_mouse", Texts.get(keyboard ? R.string.cmd_capture_keyboard_title : R.string.cmd_capture_mouse_title))
                    .grade(Grade.DEVELOPER)
                    .desc(Texts.get(R.string.cmd_capture_desc))
                    .choice("state", Texts.get(R.string.cmd_capture_state), false, "on", "off", "toggle")
                    .body(call -> {
                        String s = call.str("state");
                        Boolean on = s.isEmpty() || s.equals("toggle") ? null : call.bool("state", true);
                        String why = port.capture(keyboard, on);
                        return why != null ? Reply.fail(why) : Reply.ok(port.captureState());
                    }));
        }
        cs.add(Command.of("pocketop_quit", Texts.get(R.string.cmd_quit_title)).grade(Grade.DEVELOPER).cli("quit")
                .desc(Texts.get(R.string.cmd_quit_desc))
                .scheduled()
                .body(call -> done(port.quit(), R.string.cmd_quit_scheduled)));
        cs.add(Command.of("tile_list", Texts.get(R.string.cmd_tile_list_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_tile_list_desc))
                .body(call -> {
                    List<String[]> ts = port.tiles();
                    if (ts.isEmpty()) return Reply.fail(Texts.get(R.string.cmd_no_screen));
                    StringBuilder sb = new StringBuilder();
                    for (String[] t : ts)
                        sb.append("on".equals(t[3]) ? "* " : "  ").append(t[0]).append(" — ").append(t[1]).append(t[2].isEmpty() ? "" : " · " + t[2]).append('\n');
                    return Reply.ok(sb.toString().trim());
                }));
        cs.add(Command.of("tile_press", Texts.get(R.string.cmd_tile_press_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_tile_press_desc))
                .str("tile", Texts.get(R.string.cmd_tile_arg))
                .body(call -> {
                    String why = port.press(call.str("tile"));
                    return why != null ? Reply.fail(why) : Reply.ok(Texts.get(R.string.cmd_tile_pressed, call.str("tile")));
                }));
        cs.add(Command.of("monitor_status", Texts.get(R.string.cmd_monitor_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_monitor_status_desc))
                .body(call -> Reply.ok(port.monitor())));
        cs.add(Command.of("monitor_retry", Texts.get(R.string.cmd_monitor_retry_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_monitor_retry_desc))
                .body(call -> done(port.retryRate(), R.string.cmd_monitor_retry_done)));
        for (boolean on : new boolean[]{false, true}) {
            // 켜기는 늘 된다: 폰이 어두워 폰에서 할 수 없을 때 모니터의 터미널에서 켜는 길이다
            cs.add(Command.of(on ? "phone_screen_on" : "phone_screen_off", Texts.get(on ? R.string.cmd_phone_screen_on_title : R.string.cmd_phone_screen_off_title))
                    .cli(on ? "phone-screen on" : "phone-screen off").grade(on ? Grade.ALWAYS : Grade.DEVELOPER)
                    .desc(Texts.get(on ? R.string.cmd_phone_screen_on_desc : R.string.cmd_phone_screen_off_desc))
                    .body(call -> {
                        String why = port.phoneScreen(on);
                        return why != null ? Reply.fail(why) : Reply.ok(port.phoneScreenState());
                    }));
        }
        cs.add(Command.of("phone_screen_status", Texts.get(R.string.cmd_phone_screen_status_title)).cli("phone-screen status").grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_phone_screen_status_desc))
                .body(call -> Reply.ok(port.phoneScreenState())));
    }

    /** 앱이 데스크탑을 끄라고 한 뒤: 우분투에서도 내려갔으면 null, 아니면 그렇다는 글 */
    private static String stillOpen() {
        try {
            Guest.get().closeDesktop();
            return null;
        } catch (IOException e) {
            return Texts.get(R.string.cmd_desktop_close_failed);
        }
    }

    /** 포트의 답을 명령의 답으로: 이유가 있으면 실패, 없으면 됐다는 한 줄 */
    static Reply done(String why, int okText) { return why != null ? Reply.fail(why) : Reply.ok(Texts.get(okText)); }
}
