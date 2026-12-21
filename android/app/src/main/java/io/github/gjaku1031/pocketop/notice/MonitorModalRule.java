package io.github.gjaku1031.pocketop.notice;

import android.view.KeyEvent;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 모니터 모달에 무엇을 보이고, 모니터의 키와 마우스가 무엇을 하는지 (ADR-0038). 기다리는 줄과 답은 폰 모달과 같은
 * {@link Notices} 하나다. 여기에는 모니터에서 '확인' 으로 닫은 요청과 누르던 버튼만 있다.
 * <ul>
 * <li>모니터에서 끝낼 수 있는 것은 하기({@link PocketopRequest.Kind#ACT})와 거절뿐이다. 허용과 비밀값은 폰에서 하라는 글만 보이고
 *     ⏎ 는 모니터의 창만 닫는다 (결정 70, 기획서 17장). {@link Reply} 에 허용과 넣기가 없다.</li>
 * <li>답이 되는 키는 수식키 없는 ⏎·Esc 의 첫 누름뿐이다. 창이 바뀐 직후와 다른 키를 친 직후({@link ModalRule#GUARD_MS})에는
 *     받지 않는다: ⏎ 로 답하는 창이 글을 치는 중에 뜬다.</li>
 * <li>코드 보이기({@link PocketopRequest.Kind#SHOW})와 조용한 권유({@link PocketopRequest#quiet})는 폰에만 있다 (기획서 10장의 표).</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class MonitorModalRule {
    /** 모니터에서 누른 것이 하는 일. 허용({@link Notices#allow})과 비밀값 넣기({@link Notices#enter})는 없다 */
    enum Reply {
        /** 아무 일도 없다 (키는 삼킨다) */
        NONE,
        /** 하기: {@link Notices#act} */
        ACT,
        /** 거절·나중에: {@link Notices#deny} */
        DENY,
        /** 확인: 모니터의 창만 닫는다. 요청은 폰에서 계속 기다린다 */
        SEEN
    }

    /** 키 하나의 뜻 */
    enum Key { YES, NO, OTHER }

    /** 창의 두 버튼 */
    public enum Side { NO, YES }

    /**
     * 모니터 모달의 버튼 하나.
     *
     * @param label 기본 글의 리소스
     * @param text  요청이 정한 글. null 이면 label
     * @param reply 누르면 보낼 답
     */
    public record Button(@StringRes int label, String text, Reply reply) { }

    /**
     * 그릴 창.
     * @param count "2/3". 하나뿐이면 빈 글
     * @param phone 폰에서 할 일의 안내. 없으면 0
     */
    public record Card(long id, String count, String title, String body, @StringRes int phone, Button no, Button yes) {
        Button button(Side s) { return s == Side.YES ? yes : no; }
    }

    private final ModalRule rule = new ModalRule();
    /** 마우스 왼쪽 버튼을 누르고 있는 창의 버튼. 그 위에서 떼야 답이다 */
    private Side armed;

    /**
     * 그 키가 답인가. 수식키와 같이 누른 것은 프로그램의 단축키라 (Alt+Enter) 답이 아니다
     *
     * @param code 안드로이드 키코드
     * @param bare 수식키 없이 눌렀다
     * @return Enter 면 YES, Esc 면 NO, 그 밖은 OTHER
     */
    public static Key keyOf(int code, boolean bare) {
        if (!bare) return Key.OTHER;
        if (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) return Key.YES;
        return code == KeyEvent.KEYCODE_ESCAPE ? Key.NO : Key.OTHER;
    }

    /**
     * 기다리는 줄이나 설정이 바뀌었다.
     * @param on 모니터에 띄워도 된다 (설정 '모니터에서도 알림 받기')
     */
    ModalRule.Act update(List<Notices.Waiting> waiting, boolean on, long now) {
        List<Notices.Waiting> mine = new ArrayList<>();
        if (on) for (Notices.Waiting w : waiting) if (w.request().kind() != PocketopRequest.Kind.SHOW && !w.request().quiet()) mine.add(w);
        ModalRule.Act act = rule.update(mine, now);
        // 누르던 버튼은 앞 창의 것이다: 그 사이 뜬 요청의 답이 되면 안 된다
        if (act == ModalRule.Act.SWAP) armed = null;
        return act;
    }

    /**
     * 지금 그릴 창. 없으면 null
     *
     * @return 창의 글과 버튼
     */
    public Card card() {
        ModalRule.Shown s = rule.shown();
        if (s == null) return null;
        PocketopRequest r = s.waiting().request();
        String count = s.total() > 1 ? s.at() + "/" + s.total() : "";
        Button ok = new Button(R.string.notice_monitor_ok, null, Reply.SEEN);
        switch (r.kind()) {
            case ACT:
                return new Card(s.waiting().id(), count, r.title(), r.body(), 0,
                        new Button(R.string.notice_button_later, r.no(), Reply.DENY), new Button(R.string.notice_monitor_ok, r.yes(), Reply.ACT));
            case APPROVE: case ALLOW:
                return new Card(s.waiting().id(), count, r.title(), r.body(), R.string.notice_monitor_confirm,
                        new Button(R.string.notice_button_deny, null, Reply.DENY), ok);
            case SECRET:
                return new Card(s.waiting().id(), count, r.title(), r.body(), R.string.notice_monitor_enter,
                        new Button(R.string.notice_button_later, null, Reply.DENY), ok);
            default:
                throw new IllegalStateException(r.kind().name());
        }
    }

    /**
     * 버튼을 그릴지. 비밀값을 받는 동안에는 키와 마우스가 폰의 입력칸으로 간다: 눌러도 듣지 않는 버튼을 보이지 않는다.
     * 폰의 창만 닫았으면(바깥 누름) 키가 다시 이리로 오므로 버튼도 다시 보인다.
     * @param focused 앱의 화면이 포커스를 쥐고 있다 (키와 마우스가 모니터로 온다)
     * @return 그리면 참
     */
    public boolean buttons(boolean focused) {
        ModalRule.Shown s = rule.shown();
        return s != null && (focused || s.waiting().request().kind() != PocketopRequest.Kind.SECRET);
    }

    /**
     * 창이 떠 있는 동안의 키 누름 하나 (뗌은 알리지 않는다).
     * @param first 반복이 아닌 첫 누름
     * @param at    그 누름의 때 (창이 바뀐 때와 같은 시계)
     */
    Reply key(Key k, boolean first, long at) {
        Card c = card();
        if (c == null) return Reply.NONE;
        // 답이 아닌 누름은 모두 '글을 치는 중' 이다. 받지 않은 ⏎ 도 그렇다: 빈 줄을 내려고 ⏎ 를 이어 치면 몇 번째가 답이 된다
        if (k == Key.OTHER || !first || !rule.takes(at)) { rule.typed(at); return Reply.NONE; }
        return c.button(k == Key.YES ? Side.YES : Side.NO).reply();
    }

    /**
     * 마우스 왼쪽 버튼을 눌렀다. on = 커서 아래의 버튼 (없으면 null), at = 누른 때
     *
     * @param on 커서 아래의 버튼, 없으면 null
     * @param at 누른 때 (ms): 창이 바뀐 직후의 누름은 받지 않는다
     */
    public void press(Side on, long at) { armed = on != null && card() != null && rule.takes(at) ? on : null; }

    /** 마우스 왼쪽 버튼을 뗐다. on = 커서 아래의 버튼 (없으면 null). 누른 그 버튼에서 떼야 답이다 */
    Reply release(Side on) {
        Side was = armed;
        armed = null;
        Card c = card();
        return was == null || was != on || c == null ? Reply.NONE : c.button(was).reply();
    }

    /**
     * 누르고 있는 버튼 (그림). 없으면 null
     *
     * @return 버튼, 없으면 null
     */
    public Side armed() { return armed; }

    /** {@link Reply#SEEN}: 보이던 요청을 모니터에 다시 띄우지 않는다. 다음 요청은 {@link #update} 가 띄운다 */
    void seen() {
        ModalRule.Shown s = rule.shown();
        if (s != null) rule.later(List.of(s.waiting()));
        armed = null;
    }

    /** 모니터 화면이 닫혔다 */
    void reset() {
        rule.reset();
        armed = null;
    }
}
