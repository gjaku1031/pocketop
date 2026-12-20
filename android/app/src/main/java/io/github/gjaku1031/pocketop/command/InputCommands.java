package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 입력 넣기 명령 (PRD 결정 110, ADR-0070 결정 4): {@code input key}·{@code input combo}·{@code input click}. 키 시험을 폰 안에서 끝까지 하려는 것이다.
 * <ul>
 * <li>기본 길: 앱의 입력 입구를 흉내 낸다. 바깥 키보드의 키가 지나는 풀이(한글 조합·키 갈래·단축키)를 그대로 타고 데스크톱이나 폰 터미널로 간다.
 *     등급은 ADR 대로 개발자 옵션이다. 다만 게임 스트리밍 PC 와 모니터 모달로 가는 갈래는 넣지 않는다: 다른 컴퓨터에 사람 대신 치지 않고,
 *     Pocketop 이 묻는 창에 사람 대신 답하지 않게. 안드로이드로 돌려보내는 키(시스템 키)도 넣지 않는다.</li>
 * <li>{@code --real}: 진짜 키보드와 같은 길. 폰의 셸로 안드로이드에 키를 넣어 앱이 안드로이드에서 받는 데부터 지난다 (무선 디버깅이 필요하다).
 *     안드로이드에 들어간 키는 그때 앞에 있는 앱이 받으므로 그때마다 폰에서 허용을 받고({@link Command#asksWhen}), 허용 창에 넣을 키를 보인다.
 *     Pocketop 이 앞에 있을 때만 넣는다.</li>
 * </ul>
 * 넣을 수 있는 키는 {@link #KEYS} 의 키보드 키뿐이다: 홈·뒤로·전원·볼륨 같은 폰의 키는 이름이 없어 넣지 못한다.
 * 서버(원격 통로)에서는 안 된다 (서버 허용 표시 없음). 안드로이드 API 를 쓰지 않는다 (InputCommandsTest).
 */
public final class InputCommands {
    /** 폰 화면 (운영은 {@code ScreenFeatures}). 할 수 없으면 그 이유(앱의 언어)를, 됐으면 null 을 돌려준다 */
    public interface Port {
        /**
         * 키들을 차례로 누르고 거꾸로 뗀다 (하나면 그 키 하나).
         * @param codes 안드로이드 키코드들 ({@link #KEYS} 의 값, 누르는 차례)
         * @param real  진짜 키보드의 길(폰의 셸로 안드로이드에)이면 true, 앱의 입력 입구면 false
         * @return 할 수 없는 이유. 됐으면 null
         */
        String keys(int[] codes, boolean real);

        /**
         * 모니터의 그 자리를 마우스로 누른다 (앱의 마우스 입구로 커서를 옮기고 누르고 뗀다).
         * @param x      모니터 가로 픽셀
         * @param y      모니터 세로 픽셀
         * @param button {@code left}·{@code right}·{@code middle}, 옮기기만 하면 빈 글
         * @return 할 수 없는 이유. 됐으면 null
         */
        String click(int x, int y, String button);
    }

    /** 한 번에 누르는 키의 가장 많은 수 */
    static final int MAX_KEYS = 6;
    /** 모니터 좌표의 가장 큰 값 (8K 의 가로보다 넉넉히) */
    static final int MAX_XY = 16384;

    /**
     * 넣을 수 있는 키: 이름 → 안드로이드 키코드 ({@code KeyEvent.KEYCODE_*} 의 값). 키보드에 있는 키만 둔다.
     * 폰의 키(홈 {@code KEYCODE_HOME}·뒤로·전원·볼륨·앱 전환·알림)는 두지 않는다: 이름으로 부를 수 없으니 넣을 수도 없다.
     * {@code home}·{@code end} 는 글 편집의 줄 처음·끝({@code MOVE_HOME}·{@code MOVE_END})이다.
     */
    public static final Map<String, Integer> KEYS;
    static {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (char c = 'a'; c <= 'z'; c++) m.put(String.valueOf(c), 29 + (c - 'a'));   // KEYCODE_A = 29
        for (char c = '0'; c <= '9'; c++) m.put(String.valueOf(c), 7 + (c - '0'));    // KEYCODE_0 = 7
        for (int i = 1; i <= 12; i++) m.put("f" + i, 130 + i);                          // KEYCODE_F1 = 131
        String[][] named = {
                {"enter", "66"}, {"tab", "61"}, {"space", "62"}, {"backspace", "67"}, {"delete", "112"}, {"escape", "111"}, {"esc", "111"},
                {"insert", "124"}, {"home", "122"}, {"end", "123"}, {"pageup", "92"}, {"pagedown", "93"},
                {"up", "19"}, {"down", "20"}, {"left", "21"}, {"right", "22"},
                {"comma", "55"}, {"period", "56"}, {"minus", "69"}, {"equals", "70"}, {"leftbracket", "71"}, {"rightbracket", "72"},
                {"backslash", "73"}, {"semicolon", "74"}, {"apostrophe", "75"}, {"slash", "76"}, {"grave", "68"},
                {"shift", "59"}, {"rshift", "60"}, {"ctrl", "113"}, {"rctrl", "114"}, {"alt", "57"}, {"ralt", "58"},
                {"meta", "117"}, {"rmeta", "118"}, {"capslock", "115"},
        };
        for (String[] n : named) m.put(n[0], Integer.parseInt(n[1]));
        KEYS = Collections.unmodifiableMap(m);
    }

    private InputCommands() { }

    /** 진짜 길에서 받지 않는 키: Meta(⊞·⌘). 안드로이드의 시스템 단축키(Meta+H 홈 등)를 낼 수 있다 (판·제조사마다 다르다) */
    static final java.util.Set<Integer> NOT_REAL = java.util.Set.of(117, 118);

    /** 키 인자를 폰에 묻기 전에 거른다: 모르는 이름·중복·너무 많음, 진짜 길의 Meta. 됐으면 null */
    private static String check(Call call, String text, int max) {
        int[] cs = codes(text, max);
        if (cs == null) return Texts.get(R.string.cmd_input_bad_key, text, MAX_KEYS);
        if (call.bool("real", false)) for (int c : cs) if (NOT_REAL.contains(c)) return Texts.get(R.string.cmd_input_real_meta);
        return null;
    }

    /**
     * 입력 넣기 명령(키·글·마우스)을 넣는다.
     *
     * @param cs   채울 명령 코어
     * @param port 폰 화면 (문서를 만들 때는 null)
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("input_key", Texts.get(R.string.cmd_input_key_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_input_key_desc))
                .str("key", Texts.get(R.string.cmd_input_key_arg))
                .optFlag("real", Texts.get(R.string.cmd_input_real_arg))
                .check(call -> check(call, call.str("key"), 1))
                .asksWhen(call -> call.bool("real", false))
                .warn(call -> Texts.get(R.string.cmd_input_real_warn, call.str("key")))
                .body(call -> keys(port, call, 1)));
        cs.add(Command.of("input_combo", Texts.get(R.string.cmd_input_combo_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_input_combo_desc))
                .str("keys", Texts.get(R.string.cmd_input_combo_arg, MAX_KEYS))
                .optFlag("real", Texts.get(R.string.cmd_input_real_arg))
                .check(call -> check(call, call.str("keys"), MAX_KEYS))
                .asksWhen(call -> call.bool("real", false))
                .warn(call -> Texts.get(R.string.cmd_input_real_warn, call.str("keys")))
                .body(call -> keys(port, call, MAX_KEYS)));
        cs.add(Command.of("input_click", Texts.get(R.string.cmd_input_click_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_input_click_desc))
                .integer("x", Texts.get(R.string.cmd_input_click_x))
                .integer("y", Texts.get(R.string.cmd_input_click_y))
                .choice("button", Texts.get(R.string.cmd_input_click_button), false, "left", "right", "middle")
                .check(call -> {
                    int x = call.integer("x", -1), y = call.integer("y", -1);
                    String b = call.str("button");
                    if (!b.isEmpty() && !java.util.List.of("left", "right", "middle").contains(b)) return Texts.get(R.string.cmd_input_bad_button, b);
                    return x < 0 || y < 0 || x > MAX_XY || y > MAX_XY ? Texts.get(R.string.cmd_input_bad_point, MAX_XY) : null;
                })
                .body(call -> {
                    String b = call.str("button").isEmpty() ? "left" : call.str("button");
                    String why = port.click(call.integer("x", 0), call.integer("y", 0), b);
                    return why != null ? Reply.fail(why) : Reply.ok(Texts.get(R.string.cmd_input_clicked, call.integer("x", 0), call.integer("y", 0), b));
                }));
        cs.add(Command.of("input_move", Texts.get(R.string.cmd_input_move_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_input_move_desc))
                .integer("x", Texts.get(R.string.cmd_input_click_x))
                .integer("y", Texts.get(R.string.cmd_input_click_y))
                .check(call -> {
                    int x = call.integer("x", -1), y = call.integer("y", -1);
                    return x < 0 || y < 0 || x > MAX_XY || y > MAX_XY ? Texts.get(R.string.cmd_input_bad_point, MAX_XY) : null;
                })
                .body(call -> {
                    String why = port.click(call.integer("x", 0), call.integer("y", 0), "");
                    return why != null ? Reply.fail(why) : Reply.ok(Texts.get(R.string.cmd_input_moved, call.integer("x", 0), call.integer("y", 0)));
                }));
    }

    private static Reply keys(Port port, Call call, int max) {
        String text = max == 1 ? call.str("key") : call.str("keys");
        int[] cs = codes(text, max);
        boolean real = call.bool("real", false);
        String why = port.keys(cs, real);
        return why != null ? Reply.fail(why) : Reply.ok(Texts.get(real ? R.string.cmd_input_sent_real : R.string.cmd_input_sent, text.trim().toLowerCase(Locale.ROOT)));
    }

    /**
     * {@code --real} 이 폰의 셸에 줄 명령. 키코드는 {@link #KEYS} 의 수라 셸에 그대로 넣어도 된다.
     * @param codes 키코드들 (하나면 {@code keyevent}, 여럿이면 함께 누르는 {@code keycombination})
     * @return 셸 명령 한 줄
     */
    public static String shellLine(int[] codes) {
        StringBuilder sb = new StringBuilder(codes.length == 1 ? "input keyboard keyevent" : "input keyboard keycombination");
        for (int c : codes) {
            if (!KEYS.containsValue(c)) throw new IllegalArgumentException("넣을 수 없는 키코드: " + c);
            sb.append(' ').append(c);
        }
        return sb.toString();
    }

    /**
     * 키 이름들을 키코드로. {@code +} 나 빈칸으로 잇는다 ({@code ctrl+space}, {@code ctrl alt t}). 대소문자는 가리지 않는다.
     * @param text 사람이 준 글
     * @param max  가장 많은 키 수
     * @return 키코드들 (누르는 차례). 모르는 이름이 있거나, 비었거나, 너무 많거나, 같은 키가 두 번이면 null
     */
    static int[] codes(String text, int max) {
        if (text == null) return null;
        List<Integer> out = new ArrayList<>();
        for (String w : text.trim().toLowerCase(Locale.ROOT).split("[+\\s]+")) {
            if (w.isEmpty()) continue;
            Integer c = KEYS.get(w);
            if (c == null || out.contains(c)) return null;
            out.add(c);
        }
        if (out.isEmpty() || out.size() > max) return null;
        int[] a = new int[out.size()];
        for (int i = 0; i < a.length; i++) a[i] = out.get(i);
        return a;
    }
}
