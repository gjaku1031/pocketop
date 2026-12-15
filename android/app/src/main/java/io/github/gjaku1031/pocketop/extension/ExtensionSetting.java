package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.localized;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 깔린 확장이 설정 화면에 더한 항목 하나 (규격 3.8). 앱의 배경 사진도 이것으로 적는다 ({@link #app}). 값이 이 항목의 것인지는 여기서만 정한다: 화면, 게스트의 {@code pocketop-ext set},
 * 파일에 있던 값이 모두 {@link #parse} 나 {@link #valid} 를 지난다. 도는 명령(argv)은 담지 않는다 ({@link ExtensionTile} 과 같은 까닭).
 * 값은 Boolean(toggle)·Long(number)·String(choice·text·image·keys) 이다.
 *
 * @param from    보일 꼴로 다듬은 확장의 이름
 * @param group   설정의 어느 묶음에도 보이나, 확장의 화면에만이면 null
 * @param choices 고를 것: choice 는 값과 이름, image 는 묶음 안의 그림과 이름
 * @param def     기본값 (action·builtin 은 null)
 * @param command 값을 바꾸거나(apply) 누르면(run) 도는 게스트 명령이 있다
 * @param pocketop    고른 그림이 폰 화면 배경도 된다
 * @param desktop 고른 그림이 모니터 바탕화면의 배경도 된다
 */
public record ExtensionSetting(String ext, String from, String id, Type type, String label, String sub, Group group, List<Choice> choices, Object def,
                               long min, long max, long step, int maxLength, boolean command, boolean pocketop, boolean desktop, String builtin) {
    public enum Type { TOGGLE, CHOICE, NUMBER, TEXT, IMAGE, /** 단축키와 앱의 짝 ({@link KeyPairs}) */ KEYS, ACTION, BUILTIN }

    public enum Group { LOOK, UBUNTU, CONNECTION }

    /** 글의 길이의 상한: 스키마와 같다 */
    private static final int MAX_TEXT = 256;

    /** 폰의 그림을 옮겨 둔 이름의 머리 */
    static final String PHOTO = "photo-";

    public record Choice(String value, String label) { }

    /** 앱의 배경 사진이 확장의 것과 함께 설 때의 이름 (폴더, 배경의 차례, 엔진의 장부). 밑줄은 확장의 id 에 쓸 수 없다. 엔진의 APP 와 같다 */
    static final String APP = "_app";

    /** 앱의 항목인가. 아니면 확장의 것이다 */
    public boolean app() { return ext.equals(APP); }

    /**
     * 설정 › 모양의 배경 사진. 뒤의 것이 모니터에서 이긴다 (ADR-0060)
     *
     * @param desktop 모니터 바탕화면이 있다. 없으면 폰 화면 이야기만 한다
     */
    static List<ExtensionSetting> app(boolean desktop) {
        return List.of(app("picture", Texts.get(R.string.settings_wallpaper), Texts.get(desktop ? R.string.settings_wallpaper_sub : R.string.settings_wallpaper_sub_phone), true),
                app("monitor", Texts.get(R.string.settings_wallpaper_monitor), Texts.get(R.string.settings_wallpaper_monitor_sub), false));
    }

    private static ExtensionSetting app(String id, String label, String sub, boolean pocketop) {
        return new ExtensionSetting(APP, "", id, Type.IMAGE, label, sub, Group.LOOK, List.of(), "", 0, 0, 1, 0, false, pocketop, true, null);
    }

    /** 값이 될 수 있는 그림을 앱이 두는 자리, 확장의 설정 폴더 기준 */
    String pictures() { return "images/" + id; }

    /** 확장의 후보를 그 자리에 옮겨 둘 때의 이름. + 는 묶음의 경로에 쓸 수 없는 글자라 서로 다른 후보가 같은 이름이 되지 않는다 */
    static String pictureName(String image) { return image.replace('/', '+'); }

    /** 그 값은 이 후보를 고른 것인가 */
    public boolean picked(Object value, Choice image) { return name(value).equals(pictureName(image.value)); }

    /** 묶음의 사진을 골라 둔 값이다. 사람이 고르지 않았거나 ('없음') 폰의 그림을 골랐으면 아니다 */
    boolean candidate(Object value) { return choices.stream().anyMatch(c -> picked(value, c)); }

    static String name(Object path) { return ((String) path).substring(((String) path).lastIndexOf('/') + 1); }

    /** 값이 있는 항목이다 */
    public boolean valued() { return type != Type.ACTION && type != Type.BUILTIN; }

    /** @param from 다듬은 확장의 이름 */
    static List<ExtensionSetting> of(Manifest m, String from) {
        String language = Texts.locale().getLanguage();
        List<ExtensionSetting> out = new ArrayList<>();
        for (Map<String, Object> s : m.items("settings")) {
            String id = (String) s.get("id");
            Type type = Type.valueOf(((String) s.get("type")).toUpperCase(java.util.Locale.ROOT));
            List<Choice> choices = new ArrayList<>();
            for (Map<String, Object> c : Manifest.maps(s, "choices")) {
                String value = (String) (type == Type.IMAGE ? c.get("image") : c.get("value"));
                String plain = value.substring(value.lastIndexOf('/') + 1);
                choices.add(new Choice(value, c.containsKey("label") ? UntrustedText.name(localized(c.get("label"), language), plain) : plain));
            }
            String sub = s.containsKey("sub") ? UntrustedText.name(localized(s.get("sub"), language), "") : "";
            out.add(new ExtensionSetting(m.id(), from, id, type, s.containsKey("label") ? UntrustedText.name(localized(s.get("label"), language), id) : id,
                    sub.isEmpty() ? null : sub, s.containsKey("group") ? Group.valueOf(((String) s.get("group")).toUpperCase(java.util.Locale.ROOT)) : null,
                    List.copyOf(choices), type == Type.IMAGE ? "" : s.get("default"),
                    number(s, "min", 0), number(s, "max", 0), number(s, "step", 1), (int) number(s, "maxLength", MAX_TEXT),
                    s.containsKey("apply") || s.containsKey("run"), s.containsKey("pocketop"), s.containsKey("desktop"), (String) s.get("builtin")));
        }
        return List.copyOf(out);
    }

    private static long number(Map<String, Object> s, String key, long none) { return s.get(key) instanceof Number n ? n.longValue() : none; }

    /** {@link #text} 의 꼴로 온 글 → 값. 이 항목이 받을 수 없으면 null (규격 4.3 의 6) */
    public Object parse(String text) {
        Object v = switch (type) {
            case TOGGLE -> text.equals("true") ? Boolean.TRUE : text.equals("false") ? Boolean.FALSE : null;
            case NUMBER -> text.matches("-?(0|[1-9][0-9]{0,6})") ? (Object) Long.valueOf(text) : null;
            case CHOICE, TEXT, IMAGE, KEYS -> text;
            default -> null;
        };
        return valid(v) ? v : null;
    }

    /** 사람이 친 글을 값으로 받을 수 있나 */
    public boolean accepts(String text) { return parse(text) != null; }

    /** 이 항목에 저장할 수 있는 값인가. 파일의 값은 확장이 고쳤을 수 있고, 업데이트로 항목의 범위가 달라졌을 수도 있다 */
    boolean valid(Object v) {
        return switch (type) {
            case TOGGLE -> v instanceof Boolean;
            case NUMBER -> v instanceof Long n && n >= min && n <= max && (n - min) % step == 0;
            case CHOICE -> choices.stream().anyMatch(c -> c.value.equals(v));
            case TEXT -> v instanceof String s && s.codePointCount(0, s.length()) <= maxLength && s.chars().noneMatch(c -> c < ' ');
            case KEYS -> v instanceof String s && KeyPairs.of(s) != null;
            case IMAGE -> v instanceof String s && (s.isEmpty() || s.startsWith("/") && s.chars().noneMatch(c -> c < ' ') && s.endsWith("/" + SettingStore.CONFIGS + "/" + ext + "/" + pictures() + "/" + name(s))
                    && name(s).matches("[A-Za-z0-9_.+-]+\\.(png|jpg|jpeg|webp)"));
            default -> false;
        };
    }

    /** 확장에 주는 꼴: {@code pocketop-ext get} 의 출력과 {@code POCKETOP_VALUE} */
    static String text(Object value) { return String.valueOf(value); }

    /** 한 칸 옮긴 값 (dir -1·1). 끝이면 그 자리다 */
    public long step(long now, int dir) { return Math.max(min, Math.min(max - (max - min) % step, now + dir * step)); }

    /** 화면에 보일 지금 값. 켬·끔은 스위치가 보이므로 null */
    public String shown(Object value) {
        return switch (type) {
            case NUMBER, TEXT -> type == Type.TEXT ? UntrustedText.name((String) value, "") : text(value);
            case CHOICE -> choices.stream().filter(c -> c.value.equals(value)).map(Choice::label).findFirst().orElse("");
            case KEYS -> {
                List<KeyPairs.Pair> all = KeyPairs.of((String) value).all();
                yield all.isEmpty() ? Texts.get(R.string.setting_keys_none) : all.stream().map(KeyPairs.Pair::key).collect(java.util.stream.Collectors.joining(", "));
            }
            // 후보를 먼저 본다: 후보의 이름도 photo- 로 시작할 수 있다. 새 판에서 없어진 후보의 그림도 남아 있어 이름으로 보인다
            case IMAGE -> value.equals("") ? Texts.get(R.string.setting_picture_none) : choices.stream().filter(c -> picked(value, c)).map(Choice::label).findFirst()
                    .orElseGet(() -> name(value).startsWith(PHOTO) ? Texts.get(R.string.setting_picture_photo) : name(value));
            default -> null;
        };
    }
}
