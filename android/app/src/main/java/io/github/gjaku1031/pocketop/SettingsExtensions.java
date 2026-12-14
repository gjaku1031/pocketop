package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.SettingsPage.Row;
import io.github.gjaku1031.pocketop.extension.AppFeatures;
import io.github.gjaku1031.pocketop.extension.ExtensionSetting;
import io.github.gjaku1031.pocketop.extension.ExtensionSettings.Shown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;

/**
 * 확장이 더한 설정 줄 (#40, 규격 3.8)과, 같은 길로 가는 앱의 배경 사진 줄 (이 저장소 #177). 마켓의 그 확장 화면에는 모두, 설정의 묶음에는 {@code group} 을 적은 것만 보인다.
 * 누른 뒤의 일은 {@link ExtensionSettingPresses}. 안드로이드 클래스를 쓰지 않는다 (단위 시험)
 */
final class SettingsExtensions {
    /** 줄의 id 머리: 앱의 줄과 겹치지 않는다 */
    private static final String ID = "extension:";

    private SettingsExtensions() { }

    static boolean mine(Row r) { return r.id().startsWith(ID); }

    /** 설정의 그 묶음에 끼어드는 줄. 앱의 항목과 갈리게 확장의 이름을 단다 */
    static List<Row> in(SettingsPage.Group g, List<Shown> all) {
        List<Row> out = new ArrayList<>();
        for (Shown s : all) if (!s.item().app() && s.item().group() != null && s.item().group().name().equals(g.name())) out.add(row(s, true));
        return out;
    }

    /** 앱의 배경 사진의 줄 */
    static List<Row> app(List<Shown> all) {
        List<Row> out = new ArrayList<>();
        for (Shown s : all) if (s.item().app()) out.add(row(s, false));
        return out;
    }

    /** 마켓의 그 확장 화면의 줄 */
    static List<Row> of(String ext, List<Shown> all) {
        List<Row> out = new ArrayList<>();
        for (Shown s : all) if (s.item().ext().equals(ext)) out.add(row(s, false));
        return out;
    }

    /** 그 줄의 항목. 그새 확장이 지워졌으면 null */
    static Shown find(Row r, List<Shown> all) {
        for (Shown s : all) if (r.id().equals(ID + s.key())) return s;
        return null;
    }

    private static Row row(Shown s, boolean tagged) {
        ExtensionSetting i = s.item();
        Kind kind = switch (i.type()) {
            case TOGGLE -> Kind.SWITCH;
            case NUMBER -> Kind.STEP;
            case CHOICE, TEXT, IMAGE, KEYS -> Kind.PICK;
            case ACTION -> Kind.RUN;
            case BUILTIN -> Kind.OPEN;
        };
        AppFeatures.Feature f = i.type() == ExtensionSetting.Type.BUILTIN ? AppFeatures.Feature.of(i.builtin()) : null;
        List<String> sub = new ArrayList<>();
        if (tagged) sub.add(Texts.get(R.string.settings_extension_from, i.from()));
        if (i.sub() != null) sub.add(i.sub());
        if (s.rests()) sub.add(Texts.get(R.string.ext_fit_desktop));   // 깔린 확장이 쉬는 까닭은 이것 하나다 (Declared)
        return new Row(ID + s.key(), kind, f == null ? i.label() : f.title(), i.shown(s.value()), sub.isEmpty() ? null : String.join("\n", sub), Boolean.TRUE.equals(s.value()));
    }
}
