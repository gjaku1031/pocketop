package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * 게임 스트리밍 페이지에서 고르는 화질과 PC 관리: 무엇을 보이고 누르면 어느 명령을 부르는지. 값의 범위는 {@link StreamSettings} 가 정한다.
 * 그리는 쪽은 {@code MoonlightPage}. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 * 설정 화면에 두지 않는다: 게임 스트리밍이 확장이 되면 같이 떨어진다. 페이싱·여유·받이는 재며 맞추는 값이라 화면에 없다.
 */
public final class StreamMenu {
    private StreamMenu() { }

    /** 화면에 보이는 화질 키 (이 차례로) */
    static final List<String> KEYS = List.of(StreamSettings.KEY_RES, StreamSettings.KEY_FPS, StreamSettings.KEY_BITRATE, StreamSettings.KEY_CODEC,
            StreamSettings.KEY_ULL, StreamSettings.KEY_APP);

    /**
     * 화질 목록의 한 줄.
     *
     * @param key   설정 키
     * @param label 보일 이름
     * @param value 지금 값의 보일 이름
     */
    public record Row(String key, String label, String value) { }

    /**
     * 한 설정의 고를 값 하나.
     *
     * @param value 저장할 값 (빈 글 = 기본)
     * @param label 보일 이름
     * @param on    지금 고른 값이면 true
     */
    public record Option(String value, String label, boolean on) { }

    /** 부를 명령과 인자 */
    public record Call(String command, Map<String, String> args) { }

    /**
     * 설정 페이지의 줄들: 키마다 제목과 지금 값의 글.
     *
     * @param stored 키 → 저장된 값 (없으면 null)
     * @return 줄들 (정해진 키 차례)
     */
    public static List<Row> rows(UnaryOperator<String> stored) {
        List<Row> out = new ArrayList<>();
        for (String key : KEYS) out.add(new Row(key, title(key), label(key, now(key, stored.apply(key)))));
        return out;
    }

    /**
     * 그 설정 키의 제목 (앱 언어).
     *
     * @param key 설정 키
     * @return 제목
     * @throws IllegalArgumentException 모르는 키
     */
    public static String title(String key) {
        switch (key) {
            case StreamSettings.KEY_RES: return Texts.get(R.string.stream_menu_res);
            case StreamSettings.KEY_FPS: return Texts.get(R.string.stream_menu_fps);
            case StreamSettings.KEY_BITRATE: return Texts.get(R.string.stream_menu_bitrate);
            case StreamSettings.KEY_CODEC: return Texts.get(R.string.stream_menu_codec);
            case StreamSettings.KEY_ULL: return Texts.get(R.string.stream_menu_ull);
            case StreamSettings.KEY_APP: return Texts.get(R.string.stream_menu_app);
            default: throw new IllegalArgumentException(key);
        }
    }

    /**
     * 고를 것. 손으로 넣은 값이 목록에 없으면 그 값도 보인다
     *
     * @param key    설정 키
     * @param stored 저장된 값, 없으면 null
     * @return 고를 것들
     */
    public static List<Option> options(String key, String stored) {
        String now = now(key, stored);
        List<String> values = new ArrayList<>(presets(key));
        if (!values.contains(now)) values.add(now);
        List<Option> out = new ArrayList<>();
        for (String v : values) out.add(new Option(v, label(key, v), v.equals(now)));
        return out;
    }

    private static List<String> presets(String key) {
        switch (key) {
            case StreamSettings.KEY_RES: return List.of("", "1920x1080", "2560x1440", "3440x1440", "3840x2160");
            case StreamSettings.KEY_FPS: return List.of("", "60", "120");
            case StreamSettings.KEY_BITRATE: return List.of("", "20000", "40000", "80000", "150000");
            case StreamSettings.KEY_CODEC: return List.of("", "h264", "hevc", "av1");
            case StreamSettings.KEY_ULL: return List.of("", "off");
            default: return List.of("");
        }
    }

    /** 저장된 값. 기본과 뜻이 같은 글은 기본으로 본다 */
    private static String now(String key, String stored) {
        if (stored == null) return "";
        boolean same = key.equals(StreamSettings.KEY_CODEC) && stored.equals("auto") || key.equals(StreamSettings.KEY_ULL) && stored.equals("on")
                || key.equals(StreamSettings.KEY_BITRATE) && stored.equals("0") || key.equals(StreamSettings.KEY_APP) && stored.equals(StreamSettings.DEFAULT_APP);
        return same ? "" : stored;
    }

    private static String label(String key, String value) {
        boolean standard = value.isEmpty();
        switch (key) {
            case StreamSettings.KEY_RES: return standard ? Texts.get(R.string.stream_menu_as_monitor) : value.replace("x", " × ");
            case StreamSettings.KEY_FPS: return standard ? Texts.get(R.string.stream_menu_as_monitor) : value + " Hz";
            case StreamSettings.KEY_BITRATE: return standard ? Texts.get(R.string.stream_menu_auto) : megabits(value) + " Mbps";
            case StreamSettings.KEY_CODEC: return standard ? Texts.get(R.string.stream_menu_auto) : value.equals("h264") ? "H.264" : value.toUpperCase(java.util.Locale.ROOT);
            case StreamSettings.KEY_ULL: return Texts.get(standard ? R.string.setting_on : R.string.setting_off);
            default: return standard ? StreamSettings.DEFAULT_APP : value;
        }
    }

    private static String megabits(String kbps) { return new java.math.BigDecimal(kbps).movePointLeft(3).stripTrailingZeros().toPlainString(); }

    /**
     * 손으로 넣을 때의 안내. 고를 것이 전부인 키면 null
     *
     * @param key 설정 키
     * @return 안내 글, 또는 null
     */
    public static String hint(String key) {
        switch (key) {
            case StreamSettings.KEY_RES: return Texts.get(R.string.stream_menu_res_hint);
            case StreamSettings.KEY_FPS: return Texts.get(R.string.stream_menu_fps_hint);
            case StreamSettings.KEY_BITRATE: return Texts.get(R.string.stream_menu_bitrate_hint);
            case StreamSettings.KEY_APP: return Texts.get(R.string.stream_menu_app_hint);
            default: return null;
        }
    }

    /**
     * 손으로 넣은 글을 저장할 값으로. 쓸 수 없는 글이면 null. 비트레이트는 Mbps 로 받는다
     *
     * @param key  설정 키
     * @param text 친 글
     * @return 저장할 값, 또는 null
     */
    public static String typed(String key, String text) {
        String v = text.trim();
        if (v.isEmpty()) return null;
        if (key.equals(StreamSettings.KEY_RES)) v = v.replaceAll("\\s*[xX×*]\\s*", "x");
        if (key.equals(StreamSettings.KEY_BITRATE)) {
            if (!v.matches("\\d{1,3}(\\.\\d{1,3})?")) return null;
            v = new java.math.BigDecimal(v).movePointRight(3).toBigInteger().toString();
        }
        return StreamSettings.valid(key, v) ? v : null;
    }

    /**
     * 손으로 넣은 주소를 다듬는다. 읽을 수 없으면 null
     *
     * @param text 친 주소
     * @return 다듬은 주소, 또는 null
     */
    public static String address(String text) {
        String v = text.trim();
        return v.contains(" ") || StreamPc.Endpoint.parse(v) == null ? null : v;
    }

    /**
     * 설정 하나를 저장하는 명령 ({@code moonlight_set}).
     *
     * @param key   설정 키
     * @param value 저장할 값 (빈 글이면 기본으로)
     * @return 부를 명령
     */
    public static Call set(String key, String value) { return new Call("moonlight_set", Map.of("key", key, "value", value)); }
    /**
     * 그 주소의 PC 와 페어링하는 명령 ({@code moonlight_pair}).
     *
     * @param address "주소" 또는 "주소:포트"
     * @return 부를 명령
     */
    public static Call pair(String address) { return new Call("moonlight_pair", Map.of("address", address)); }
    /**
     * 고른 PC 의 처음 주소로 다시. 더해 둔 다른 주소는 남는다
     *
     * @param pc 고른 PC
     * @return 부를 명령
     */
    public static Call pairAgain(StreamPc pc) { return pair(new StreamPc.Endpoint(pc.address, pc.httpPort).spec()); }
    /**
     * 페어링한 PC 를 지우는 명령 ({@code moonlight_pc_remove}).
     *
     * @param pc 지울 PC
     * @return 부를 명령
     */
    public static Call remove(StreamPc pc) { return new Call("moonlight_pc_remove", Map.of("pc", pc.uuid)); }
    /**
     * PC 의 스트림 세션을 끝내는 명령 ({@code moonlight_session_quit}).
     *
     * @return 부를 명령
     */
    public static Call quitSession() { return new Call("moonlight_session_quit", Map.of()); }
    /**
     * 고른 PC 에 다른 주소를 더하거나 (add) 더한 주소를 뺀다
     *
     * @param add     더하면 참, 빼면 거짓
     * @param address "주소" 또는 "주소:포트"
     * @return 부를 명령
     */
    public static Call address(boolean add, String address) { return new Call("moonlight_address", Map.of("action", add ? "add" : "remove", "address", address)); }

    /**
     * 잘 된 답을 알리지 않는 명령: 바뀐 것이 이 페이지에 보인다
     *
     * @param command 명령 이름
     * @return 알리지 않으면 참
     */
    public static boolean quiet(String command) { return command.startsWith("moonlight_"); }
}
