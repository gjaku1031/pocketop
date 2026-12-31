package io.github.gjaku1031.pocketop.only;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly.Look;
import io.github.gjaku1031.pocketop.text.Texts;

/** {@code pocketop only status} 의 글. 개발자 옵션 없이도 답하므로 어떤 앱이 깔렸는지는 말하지 않고 수만 센다 */
final class OnlyStatus {
    private OnlyStatus() { }

    /**
     * @param look 켜졌는지와 짧은 상태. 되돌리지 못한 앱이 있으면 그 수가 여기 있다
     * @param v    모드의 지금
     * @param kept 사람이 남기기로 한 앱의 수
     * @return 여러 줄의 상태. 앱의 이름도 패키지도 없다
     */
    static String text(Look look, OnlyMode.View v, int kept) {
        StringBuilder b = new StringBuilder(Texts.get(look.on() ? R.string.only_is_on : R.string.only_is_off));
        if (look.sub() != null) b.append('\n').append(look.sub());
        if (v.phase() != OnlyMode.Phase.OFF) {
            b.append('\n').append(Texts.get(R.string.only_stops, v.stops())).append('\n').append(Texts.get(R.string.only_memory, v.before(), v.now()));
            count(b, R.string.only_squeezed, v.squeezed().size());
            count(b, R.string.only_left, v.left().size());
            count(b, R.string.only_busy, v.busy().size());
        }
        count(b, R.string.only_kept, kept);
        return b.toString();
    }

    private static void count(StringBuilder b, int text, int n) { if (n > 0) b.append('\n').append(Texts.get(text, n)); }
}
