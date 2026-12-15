package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.extension.ExtensionSetting;
import io.github.gjaku1031.pocketop.extension.ExtensionSettings.Shown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** 확장의 설정 줄을 누른 뒤의 일 (#40, 규격 3.8). 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용 */
final class ExtensionSettingPresses {
    /** 폰 화면의 것 */
    interface Port {
        /** 값을 바꾼다 ({@code ExtensionSettings.change}). 파일을 쓰므로 딴 스레드에서 */
        void change(ExtensionSetting s, UnaryOperator<Object> to);
        /** 확장의 후보를 값으로 한다 ({@code ExtensionSettings.choose}). 딴 스레드에서 */
        void choose(ExtensionSetting s, String image);
        /** 폰의 그림을 고르러 간다 */
        void photo(ExtensionSetting s);
        /** 고를 것을 띄운다 */
        void pick(String title, List<Choice> choices);
        /** 글을 받는다. 길이를 넘긴 글은 받지 않는다 */
        void type(ExtensionSetting s, String now, Consumer<String> done);
        /** 단축키와 앱의 짝을 고친다 */
        void pairs(ExtensionSetting s, String now);
        /** 화면 없이 띄운다 */
        void run(ExtensionRun run, Runnable failed);
        /** 앱에 든 기능의 화면을 연다 */
        void open(String builtin);
        void tell(String text);
    }

    /** @param on 지금 고른 것 */
    record Choice(String label, boolean on, Runnable then) { }

    private final Port port;

    ExtensionSettingPresses(Port port) { this.port = port; }

    void press(Shown s) {
        ExtensionSetting i = s.item();
        switch (i.type()) {
            case TOGGLE -> port.change(i, now -> !(Boolean) now);
            case CHOICE -> {
                List<Choice> out = new ArrayList<>();
                for (ExtensionSetting.Choice c : i.choices()) out.add(new Choice(c.label(), c.value().equals(s.value()), () -> port.change(i, now -> c.value())));
                port.pick(i.label(), out);
            }
            case TEXT -> port.type(i, (String) s.value(), text -> port.change(i, now -> text));
            case KEYS -> port.pairs(i, (String) s.value());
            case ACTION -> port.run(new ExtensionRun(i.ext(), ExtensionRun.Kind.SETTING, i.id(), ExtensionRun.How.RUN), () -> port.tell(i.label() + ": " + Texts.get(R.string.home_extension_failed)));
            case BUILTIN -> port.open(i.builtin());
            case IMAGE -> {
                List<Choice> out = new ArrayList<>();
                for (ExtensionSetting.Choice c : i.choices()) out.add(new Choice(c.label(), i.picked(s.value(), c), () -> port.choose(i, c.value())));
                boolean none = s.value().equals(""), own = !none && out.stream().noneMatch(Choice::on);
                out.add(new Choice(Texts.get(R.string.setting_picture_pick), own, () -> port.photo(i)));
                out.add(new Choice(Texts.get(R.string.setting_picture_none), none, () -> port.change(i, now -> "")));
                port.pick(i.label(), out);
            }
            case NUMBER -> { }
        }
    }

    /** － 나 ＋ 한 칸 */
    void step(Shown s, int dir) { port.change(s.item(), now -> s.item().step((Long) now, dir)); }
}
