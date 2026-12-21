package io.github.gjaku1031.pocketop.notice;

import android.view.KeyEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 폰 모달에 무엇을 보이고 언제부터 누름을 받을지. 기다리는 요청을 온 차례로 하나씩 보인다. 바깥을 눌러 미룬 요청은 저절로 다시 뜨지 않고,
 * 알림 타일이나 시스템 알림을 누르면 다시 뜬다. 조용한 권유({@link PocketopRequest#quiet})는 처음부터 미룬 것으로 친다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class ModalRule {
    /**
     * 창이 바뀐 뒤 이만큼(ms)은 누름과 키를 받지 않는다. 보이던 요청은 사람 손 없이도 끝난다 (부른 쪽이 그만두거나 시간이 넘음).
     * 그 자리에 다음 요청이 뜨면, 앞의 것을 읽고 내려가던 손가락이 읽지 않은 요청을 허용한다. 부른 쪽이 그때를 고를 수도 있다.
     * 바뀐 것을 보고 손을 멈추는 데 드는 시간에 창이 그려지는 시간을 더한 값이다
     */
    static final long GUARD_MS = 700;

    /**
     * 창에 보이는 요청과 그 차례.
     *
     * @param waiting 보이는 요청
     * @param at      몇 번째 (1부터)
     * @param total   기다리는 수
     */
    public record Shown(Notices.Waiting waiting, int at, int total) { }

    /** 창에 할 일: 그대로, 수만 고침(넣던 글을 잃지 않게), 닫고 {@link #shown} 을 새로 */
    public enum Act { KEEP, COUNT, SWAP }

    private final Set<Long> later = new HashSet<>();
    /** 이미 한 번 미룬 조용한 권유: 사람이 연 뒤에 다시 미루지 않게 */
    private final Set<Long> quieted = new HashSet<>();
    private Shown shown;
    /** 화면 잠금이 없어 거절했다는 안내를 보이는 중: 사람이 닫을 때까지 다음 요청을 띄우지 않는다 */
    private boolean guiding;
    /** 지금 창으로 바뀐 때 */
    private long since;
    /** 끝까지 보아야 하는 목록({@link PocketopRequest#list})의 끝이 아직 보이지 않았다 */
    private boolean unread;
    /** 이 비밀값 창에서 키를 버린 적이 있다 */
    private boolean discarded;

    /**
     * 지금 보이는 요청. 없으면 null
     *
     * @return 지금 보이는 요청과 그 차례, 없으면 null
     */
    public Shown shown() { return shown; }
    /**
     * 화면 잠금 안내를 보이는 중인지 (그동안 다음 요청을 띄우지 않는다).
     *
     * @return 안내 중이면 참
     */
    public boolean guiding() { return guiding; }

    /**
     * 기다리는 줄이 바뀌었다
     *
     * @param waiting 기다리는 요청들 (줄 차례)
     * @param now     지금 (ms, 이 규칙에 넘기는 때는 모두 같은 시계)
     * @return 창을 그대로 둘지, 차례만 고칠지, 바꿀지
     */
    public Act update(List<Notices.Waiting> waiting, long now) {
        if (guiding) return Act.KEEP;
        Shown next = pick(waiting);
        if (java.util.Objects.equals(next, shown)) return Act.KEEP;
        boolean same = next != null && shown != null && next.waiting().id() == shown.waiting().id();
        shown = next;
        if (same) return Act.COUNT;
        since = now;
        discarded = false;
        unread = next != null && next.waiting().request().list() != null;
        return Act.SWAP;
    }

    /**
     * 그때 시작한 누름(손가락을 댄 때)이나 키를 이 창의 것으로 받는가. 뗀 때로 가르면 창이 바뀌기 전에 댄 손가락이 지나간다
     *
     * @param startedAt 누름을 시작한 때 (ms)
     * @return 창이 바뀐 뒤 {@value #GUARD_MS}ms 가 지나 시작한 것이면 참
     */
    public boolean takes(long startedAt) { return startedAt - since >= GUARD_MS; }

    /**
     * 그때 답이 아닌 키를 쳤다 (모니터 모달): 글을 치는 중이다. 그 키부터 다시 {@link #GUARD_MS} 동안 답을 받지 않는다.
     * 창이 뜬 줄 모르고 이어 친 글의 Enter 가 답이 되지 않게
     */
    void typed(long at) { since = Math.max(since, at); }

    /** 비밀값 창에 온 키로 할 일: 버림, 안드로이드에 그대로, 입력칸에 포커스를 준 뒤 그대로, 넣은 글을 건넴 */
    public enum SecretKey { DROP, PASS, TO_FIELD, ENTER }

    /** 비밀값 창에서 포커스가 있는 곳 */
    public enum SecretFocus { FIELD, BUTTON, NONE }

    /**
     * 비밀값 창에 온 물리 키보드의 키. 글은 포커스가 어디 있든 입력칸으로 가고, Enter 는 '입력' 이다 (빈 칸이면 부른 쪽이 아무 일도 하지 않는다).
     * Tab 으로 고른 버튼 위의 Enter 는 그 버튼의 것이다.
     * <p>
     * 창이 바뀐 직후에 온 키는 버리고, 그 키부터 다시 {@link #GUARD_MS} 를 센다 ({@link #typed}): 터미널에 글을 치던 중에 창이 뜨면
     * 손을 멈출 때까지의 글과 Enter 가 비밀값으로 나가지 않는다. Enter 는 뗄 때 받는다: 누를 때 받으면 창이 닫힌 뒤의 뗌이 뒤의 창으로 간다
     *
     * 키를 버린 적이 있는 창에서는 키보드로 '입력' 을 할 수 없다 ({@link #discarded}): 모니터에서 글이 사라진 것을 본 사람은 잠깐 멈췄다가
     * 같은 줄을 다시 치기 쉽다. 그 줄의 Enter 가 답이 되지 않게, 창을 보고 '입력' 단추를 눌러야 한다
     *
     * @param code     안드로이드 키코드
     * @param action   KeyEvent.ACTION_DOWN·ACTION_UP
     * @param canceled 키가 취소됐다 (KeyEvent.isCanceled)
     * @param focus    창 안에서 포커스가 있는 곳
     * @param downAt   그 키를 누른 때 (ms)
     * @param at       이 사건의 때 (ms)
     * @param system 안드로이드의 키 (뒤로, 볼륨 등. {@link KeyEvent#isSystem})
     * @param glyph  글자를 내는 키 (띄어쓰기는 아니다)
     * @return 할 일
     */
    public SecretKey secretKey(int code, int action, boolean canceled, boolean system, boolean glyph, SecretFocus focus, long downAt, long at) {
        if (!takes(downAt)) {
            if (action == KeyEvent.ACTION_DOWN && !system) {
                typed(at);
                discarded = true;
            }
            return SecretKey.DROP;
        }
        if (system) return SecretKey.PASS;
        boolean enter = code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER;
        boolean press = enter || code == KeyEvent.KEYCODE_SPACE || code == KeyEvent.KEYCODE_DPAD_CENTER;
        if (discarded && (enter || press && focus == SecretFocus.BUTTON)) return SecretKey.DROP;
        if (focus == SecretFocus.BUTTON) return glyph ? SecretKey.TO_FIELD : SecretKey.PASS;
        if (enter) return action == KeyEvent.ACTION_UP && !canceled ? SecretKey.ENTER : SecretKey.DROP;
        return focus == SecretFocus.NONE ? SecretKey.TO_FIELD : SecretKey.PASS;
    }

    /**
     * 이 비밀값 창에서 치던 글을 버렸다: 답은 '입력' 단추로만 받는다
     *
     * @return 키를 버린 적이 있으면 참
     */
    public boolean discarded() { return discarded; }

    /**
     * 목록을 더 보아야 한다: 허용을 받지 않는다
     *
     * @return 목록의 끝을 아직 보지 않았으면 참
     */
    public boolean unread() { return unread; }

    /**
     * 목록을 넘겼거나 처음 그렸다. 끝이 보이면 읽은 것이고, 그때부터 다시 {@link #GUARD_MS} 동안 누름을 받지 않는다:
     * '더 보기' 를 이어 누르던 손가락이 같은 자리에 나타난 '허용' 을 누르지 않게
     *
     * @param now   지금 (ms)
     * @param end   지금 보이는 맨 아래 (px, 목록의 처음부터)
     * @param total 목록의 높이
     * @param room  보이는 자리의 높이. 0 이면 아무것도 보이지 않는다
     * @return 지금 막 끝을 보았다
     */
    public boolean saw(int end, int total, int room, long now) {
        if (!unread || room <= 0 || total <= 0 || end < total) return false;
        unread = false;
        since = Math.max(since, now);
        return true;
    }

    private Shown pick(List<Notices.Waiting> waiting) {
        Set<Long> alive = new HashSet<>();
        for (Notices.Waiting w : waiting) alive.add(w.id());
        later.retainAll(alive);
        quieted.retainAll(alive);
        for (Notices.Waiting w : waiting) if (w.request().quiet() && quieted.add(w.id())) later.add(w.id());
        for (int i = 0; i < waiting.size(); i++)
            if (!later.contains(waiting.get(i).id())) return new Shown(waiting.get(i), i + 1, waiting.size());
        return null;
    }

    /**
     * 답하지 않고 닫았다
     *
     * @param waiting 지금 기다리는 요청들 (모두 미룬다)
     */
    public void later(List<Notices.Waiting> waiting) {
        for (Notices.Waiting w : waiting) later.add(w.id());
        shown = null;
    }

    /**
     * 미룬 것도, 지금 기다리는 조용한 권유도 다시. 시스템 알림을 눌러 앱이 처음 뜰 때는 첫 {@link #update} 보다 먼저 불린다:
     * 그래서 아직 본 적 없는 권유도 여기서 받아 둔다
     *
     * @param waiting 지금 기다리는 요청들
     */
    public void again(List<Notices.Waiting> waiting) {
        later.clear();
        for (Notices.Waiting w : waiting) if (w.request().quiet()) quieted.add(w.id());
    }

    /**
     * 화면 잠금 안내로 바꾼다
     *
     * @param now 지금 (ms): 안내를 누르는 손가락도 {@value #GUARD_MS}ms 동안 받지 않는다
     */
    public void guide(long now) { guiding = true; shown = null; since = now; }

    /** 안내를 닫았다. 다음 요청은 {@link #update} 가 띄운다 */
    public void guided() { guiding = false; }

    /** 화면이 내려가 창을 닫았다 */
    public void reset() { guiding = false; shown = null; }
}
