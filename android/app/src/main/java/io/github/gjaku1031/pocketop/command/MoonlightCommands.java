package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.moonlight.StreamAnswer;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Map;
import java.util.function.Consumer;

/**
 * 문라이트 명령: 화질·주소·PC 추가/고르기/지우기/세션 끝내기·페어링.
 * 폰 화면 문라이트 페이지의 PC 추가·관리·화질도 이 명령을 부른다 ({@code moonlight.StreamMenu}). 스트림의 규칙은 {@code moonlight.MoonlightStream} 그대로다.
 */
public final class MoonlightCommands {
    /** 문라이트 스트림. 운영은 Session 의 MoonlightStream (메인 스레드) */
    public interface Port {
        /** @return 상태 한 줄 (붙음·끊김·페어링 중, 고른 PC) */
        String status();
        /** @return 화질 설정: 키 → {지금 값(없으면 ""), 설명·넣을 수 있는 값} */
        Map<String, String[]> settings();
        /**
         * 화질 설정 하나를 바꾼다. 다음 연결부터 따른다.
         *
         * @param key   설정 키 ({@link #settings} 의 키)
         * @param value 새 값, 빈 값이면 기본으로
         * @return 바꿨으면 true, 맞지 않는 키·값이면 false
         */
        boolean set(String key, String value);
        /**
         * 고른 PC 의 주소를 보거나 바꾼다.
         *
         * @param action  list·add·remove·set
         * @param address PC 의 주소 (list 면 빈 글)
         * @return 됐는지와 글. 글은 부른 쪽의 언어로 꺼낸다
         */
        StreamAnswer address(String action, String address);
        /** @return 연결을 끊고 PC 세션을 끝내기 시작했는지와 글 */
        StreamAnswer endSession();
        /** @return 페어링한 PC 들 한 줄씩 (고른 PC 는 * 표) */
        String pcs();
        /**
         * PC 를 골라 지운다.
         *
         * @param pc 이름·주소·UUID 가운데 하나
         * @return 답 한 줄, 그런 PC 가 없으면 null
         */
        String forget(String pc);
        /**
         * 다음에 붙을 PC 를 고른다. 붙지는 않는다. 다른 PC 와 붙어 있던 연결은 끊는다.
         *
         * @param pc 이름·주소·UUID 가운데 하나
         * @return 답 한 줄, 그런 PC 가 없으면 null
         */
        String choose(String pc);
        /**
         * 그 주소의 PC 와 페어링을 시작한다. 끝은 {@link #pairing}·{@link #paired} 로 본다.
         *
         * @param address PC 의 주소 (사람이 넣은 글 그대로)
         * @return PC 에서 넣을 PIN
         * @throws java.io.IOException 시작하지 못했다
         */
        String startPairing(String address) throws java.io.IOException;
        /** @return 페어링이 아직 도는 중인가 */
        boolean pairing();
        /** @return 마지막으로 시작한 페어링이 됐는가 (상태 글은 언어마다 다르고 바로 연결 글로 바뀌어 글로는 가를 수 없다) */
        boolean paired();
        /** 페어링이 끝났다: 폰 모달의 PIN 을 거둔다 */
        void pairingOver();
    }

    private MoonlightCommands() { }

    private static Reply reply(StreamAnswer a) {
        String text = a.text().get();
        return switch (a.kind()) {
            case DONE -> Reply.ok(text);
            case BAD_ADDRESS -> Reply.fail(text, Exit.USAGE);
            case NOT_NOW -> Reply.fail(text);
        };
    }

    /**
     * 문라이트 명령을 넣는다.
     *
     * @param all  넣을 명령 코어
     * @param port 문라이트 스트림
     */
    public static void add(Commands all, Port port) {
        Consumer<Command> cs = all::add;
        cs.accept(Command.of("moonlight_status", Texts.get(R.string.moon_cmd_status_title)).fromServer().grade(Grade.ALWAYS).cli("stream status")
                .desc(Texts.get(R.string.moon_cmd_status_desc))
                .body(call -> {
                    StringBuilder sb = new StringBuilder();
                    for (Map.Entry<String, String[]> e : port.settings().entrySet()) {
                        String v = e.getValue()[0];
                        sb.append(e.getKey()).append(" = ").append(v.isEmpty() ? Texts.get(R.string.moon_cmd_default) : v).append(" — ").append(e.getValue()[1]).append('\n');
                    }
                    return Reply.ok(Texts.get(R.string.moon_cmd_status, port.status(), port.pcs(), sb.toString().trim()));
                }));
        cs.accept(Command.of("moonlight_set", Texts.get(R.string.moon_cmd_set_title)).fromServer().grade(Grade.DEVELOPER).cli("stream set")
                .desc(Texts.get(R.string.moon_cmd_set_desc))
                .str("key", Texts.get(R.string.moon_cmd_set_key))
                .optStr("value", Texts.get(R.string.moon_cmd_set_value))
                .body(call -> {
                    String key = call.str("key"), value = call.str("value");
                    Map<String, String[]> keys = port.settings();
                    if (!keys.containsKey(key)) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_unknown_key, key, String.join(", ", keys.keySet())));
                    String before = keys.get(key)[0];
                    if (!port.set(key, value)) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_bad_value, key, value, keys.get(key)[1]));
                    return Reply.ok(Texts.get(R.string.moon_cmd_changed, key,
                            before.isEmpty() ? Texts.get(R.string.moon_cmd_default) : before, value.isEmpty() ? Texts.get(R.string.moon_cmd_default) : value));
                }));
        cs.accept(Command.of("moonlight_address", Texts.get(R.string.moon_cmd_address_title)).grade(Grade.DEVELOPER).cli("stream address")
                .desc(Texts.get(R.string.moon_cmd_address_desc))
                .choice("action", Texts.get(R.string.moon_cmd_address_action), true, "list", "add", "remove", "set")
                .optStr("address", Texts.get(R.string.moon_cmd_address_arg))
                .body(call -> {
                    String a = call.str("action"), addr = call.str("address");
                    if (!a.equals("list") && addr.isEmpty()) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_address_needed));
                    if (addr.contains(" ")) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_address_space));
                    if (!java.util.Set.of("list", "add", "remove", "set").contains(a)) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_unknown_action, a));
                    return reply(port.address(a, addr));
                }));
        cs.accept(Command.of("moonlight_pc_select", Texts.get(R.string.moon_cmd_select_title)).grade(Grade.DEVELOPER).cli("stream pc select")
                .desc(Texts.get(R.string.moon_cmd_select_desc))
                .str("pc", Texts.get(R.string.moon_cmd_remove_arg))
                .body(call -> {
                    String r = port.choose(call.str("pc"));
                    if (r == null) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_unknown_pc, call.str("pc"), port.pcs()));
                    return Reply.ok(r);
                }));
        cs.accept(Command.of("moonlight_pc_remove", Texts.get(R.string.moon_cmd_remove_title)).grade(Grade.DEVELOPER).cli("stream pc remove")
                .desc(Texts.get(R.string.moon_cmd_remove_desc))
                .str("pc", Texts.get(R.string.moon_cmd_remove_arg))
                .body(call -> {
                    String r = port.forget(call.str("pc"));
                    if (r == null) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_unknown_pc, call.str("pc"), port.pcs()));
                    return Reply.ok(r);
                }));
        cs.accept(Command.of("moonlight_session_quit", Texts.get(R.string.moon_cmd_quit_title)).grade(Grade.DEVELOPER).cli("stream session quit")
                .desc(Texts.get(R.string.moon_cmd_quit_desc))
                .body(call -> reply(port.endSession())));
        cs.accept(Command.of("moonlight_pair", Texts.get(R.string.moon_cmd_pair_title)).grade(Grade.DEVELOPER).cli("stream pair")
                .desc(Texts.get(R.string.moon_cmd_pair_desc))
                .str("address", Texts.get(R.string.moon_cmd_pair_arg))
                .task()
                .body(call -> {
                    String addr = call.str("address");
                    if (addr.contains(" ")) throw new Call.BadArgs(Texts.get(R.string.moon_cmd_address_space));
                    String pin = port.startPairing(addr);
                    String say = Texts.get(R.string.moon_cmd_pair_enter, addr.replaceAll(":\\d+$", ""), pin);
                    call.progress(say);
                    try {
                        while (port.pairing()) {
                            Thread.sleep(500);
                        }
                    } finally { port.pairingOver(); }
                    String status = port.status();
                    return port.paired() ? Reply.ok(status) : Reply.fail(Texts.get(R.string.moon_cmd_pair_failed, pin, status));
                }));
    }
}
