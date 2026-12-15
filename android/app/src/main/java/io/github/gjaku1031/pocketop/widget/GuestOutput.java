package io.github.gjaku1031.pocketop.widget;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Bar;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Detail;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Item;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 게스트 명령이 낸 글을 위젯 값으로 (확장 규격 3.6 의 "게스트 명령이 값을 내는 법") */
public final class GuestOutput {
    /** 읽는 길이. 넘는 것은 버린다 */
    public static final int MAX_BYTES = 4096;
    /** 글 하나의 길이 (코드포인트) */
    static final int MAX_TEXT = 64;
    static final int MAX_BARS = 4, MAX_LINES = 8;

    /** 읽을 수 없는 출력. 실패로 친다. 까닭은 로그에만 쓴다 */
    @SuppressWarnings("serial")
    public static final class Unreadable extends Exception {
        Unreadable(String why) { super(why); }
    }

    private GuestOutput() { }

    @NotShown("까닭은 로그에만")
    public static WidgetValue parse(String out) throws Unreadable {
        String s = out.strip();
        if (s.isEmpty()) throw new Unreadable("빈 출력");
        if (!s.startsWith("{")) {
            String line = clean(s.split("\n", 2)[0]);
            if (line.isEmpty()) throw new Unreadable("보이는 글자가 없음");
            return WidgetValue.text(line);
        }
        try {
            JSONObject o = new JSONObject(s);
            if (Boolean.TRUE.equals(o.opt("hidden"))) return WidgetValue.HIDDEN;
            List<Bar> bars = new ArrayList<>();
            List<Line> lines = new ArrayList<>();
            for (Item i : items(o)) {
                if (bars.size() < MAX_BARS) bars.add(new Bar(i.label(), i.value(), Float.NaN, i.text(), i.tone()));
                lines.add(new Line(i.label(), i.text(), i.tone(), i.note(), Tone.MUTED));
            }
            float value = value(o);
            Object d = o.opt("detail");
            if (d != null && !(d instanceof JSONObject)) throw new Unreadable("detail 이 객체가 아님");
            return new WidgetValue(shown(text(o, "text"), value), value, icon(o), tone(o), bars, lines, null,
                    d == null ? null : new Detail(text((JSONObject) d, "title"), items((JSONObject) d)), Boolean.TRUE.equals(o.opt("spin")),
                    Boolean.FALSE.equals(o.opt("label")));
        } catch (JSONException e) {
            throw new Unreadable("JSON 이 아님");
        }
    }

    @NotShown("까닭은 로그에만")
    private static List<Item> items(JSONObject o) throws Unreadable, JSONException {
        List<Item> out = new ArrayList<>();
        JSONArray items = array(o, "items");
        for (int i = 0; items != null && i < Math.min(items.length(), MAX_LINES); i++) {
            JSONObject item = items.getJSONObject(i);
            float value = value(item);
            out.add(new Item(text(item, "label"), value, shown(text(item, "text"), value), tone(item), text(item, "note")));
        }
        return out;
    }

    /** 글이 없으면 값을 퍼센트로, 둘 다 없으면 줄표 */
    private static String shown(String text, float value) {
        return !text.isEmpty() ? text : Float.isNaN(value) ? WidgetValue.DASH : Math.round(value * 100) + "%";
    }

    @NotShown("까닭은 로그에만")
    private static JSONArray array(JSONObject o, String key) throws Unreadable {
        Object v = o.opt(key);
        if (v == null || v instanceof JSONArray) return (JSONArray) v;
        throw new Unreadable(key + " 가 배열이 아님");
    }

    @NotShown("까닭은 로그에만")
    private static String text(JSONObject o, String key) throws Unreadable {
        Object v = o.opt(key);
        if (v == null) return "";
        if (v instanceof String s) return clean(s);
        throw new Unreadable(key + " 가 글이 아님");
    }

    /** 0~1 을 조금 넘는 것은 셈의 끝자리다: 자른다 */
    @NotShown("까닭은 로그에만")
    private static float value(JSONObject o) throws Unreadable {
        Object v = o.opt("value");
        if (v == null) return Float.NaN;
        if (v instanceof Number n && n.doubleValue() >= -0.01 && n.doubleValue() <= 1.01) return Math.max(0, Math.min(1, n.floatValue()));
        throw new Unreadable("value 가 0~1 의 수가 아님: " + v);
    }

    @NotShown("까닭은 로그에만")
    private static String icon(JSONObject o) throws Unreadable {
        String s = text(o, "icon");
        if (s.isEmpty()) return null;
        if (s.matches("nf:[0-9a-fA-F]{4,5}")) {
            int c = Integer.parseInt(s.substring(3), 16);
            if (Character.getType(c) == Character.PRIVATE_USE) return Character.toString(c);
        }
        throw new Unreadable("icon 이 nf:<16진 코드> 가 아님: " + s);
    }

    @NotShown("까닭은 로그에만")
    private static Tone tone(JSONObject o) throws Unreadable {
        String s = text(o, "tone");
        if (s.isEmpty()) return Tone.NORMAL;
        for (Tone t : Tone.values()) if (t.name().toLowerCase(Locale.ROOT).equals(s)) return t;
        throw new Unreadable("모르는 tone: " + s);
    }

    /** 제어 글자와 글의 방향을 뒤집는 글자를 빼고 한도에서 자른다 */
    static String clean(String s) {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (int i = 0, c; i < s.length() && n < MAX_TEXT; i += Character.charCount(c)) {
            c = s.codePointAt(i);
            boolean turns = c == 0x200E || c == 0x200F || c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069;
            if (Character.isISOControl(c) || turns || c == 0x2028 || c == 0x2029) continue;
            b.appendCodePoint(c);
            n++;
        }
        return b.toString().strip();
    }
}
