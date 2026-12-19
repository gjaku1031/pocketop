package io.github.gjaku1031.pocketop.notify;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 폰 화면 오른쪽 칸의 알림 목록 (#195, 앱 위젯 {@code pocketop/alerts}). 확장이 {@code pocketop-ext notify} 로 보낸 알림을 메모리에만 쥔다:
 * 확장이 쓴 글이라 파일과 로그에 남기지 않고 (ADR-0063 결정 3), 앱을 다시 켜면 빈 채로 시작한다. 지난 알림과 섞지 않는다.
 * <ul>
 * <li>줄의 열쇠는 확장 id 와 묶음이다. 같은 묶음은 한 줄이고 새 것이 덮으며 맨 위로 온다. 묶음이 없으면 알림마다 한 줄.</li>
 * <li>{@link #MAX} 줄까지, 최근 것이 위. 넘치면 가장 오래된 줄이 빠진다.</li>
 * <li>줄이 빠지는 길: 누름({@link #take}), 확장의 {@code clear}({@link #clear}), 넘침, 사람이 그 확장의 알림을 끔({@link #drop}).</li>
 * <li>폰의 알림창에는 에이전트의 알림({@code notify --agent})만, 폰 화면이 화면에 없을 때만 간다. 줄이 빠지면 알림창의 같은 줄도 지운다.</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다 (단위 시험). 아무 스레드에서: 부탁은 소켓의 스레드에서, 누름은 메인에서 온다.
 */
public final class SideAlerts {
    /** 보일 줄의 수 (예전 Pocketop 의 AgentBoard.MAX_ROWS) */
    public static final int MAX = 8;

    /**
     * 알림 하나. 글은 이미 다듬은 것이다 ({@code extension.UntrustedText}).
     *
     * @param tag   묶음. 적지 않았으면 null 이고, 그런 알림은 저마다 한 줄이다
     * @param title 적지 않았으면 빈 글
     * @param aloud 소리와 진동을 낸다
     * @param agent 에이전트의 알림이면 그 종류 ({@code claude}·{@code codex}·{@code other}), 아니면 null (#195)
     * @param open  줄을 누르면 돌릴 확장의 제 명령과 인자. 없으면 빈 목록 (#195)
     */
    public record Alert(String ext, String name, String tag, String title, String text, boolean aloud, String agent, List<String> open) {
        public Alert { open = List.copyOf(open); }
        public Alert(String ext, String name, String tag, String title, String text, boolean aloud) { this(ext, name, tag, title, text, aloud, null, List.of()); }
    }

    /** 폰의 알림창 */
    public interface Phone {
        /** 띄운다. key 가 같은 것은 덮는다 */
        void post(String key, Alert a);
        void cancel(String key);
    }

    /**
     * 줄 하나.
     *
     * @param key    줄의 열쇠 (알림창의 줄과 같다)
     * @param at     온 때 (벽시계 ms)
     * @param posted 알림창에도 띄웠다
     */
    public record Row(String key, Alert alert, long at, boolean posted) { }

    private final Phone phone;
    /** 최근 것이 앞 */
    private final List<Row> rows = new ArrayList<>();
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private boolean shown;
    private long seq;

    public SideAlerts(Phone phone) { this.phone = phone; }

    /** 폰 화면이 화면에 떠 있다 (Activity 의 onStart·onStop) */
    public synchronized void shown(boolean on) { shown = on; }

    /** 줄이 바뀌면 부른다. 부르는 스레드는 정하지 않는다 */
    public void addObserver(Runnable r) { observers.add(r); }
    public void removeObserver(Runnable r) { observers.remove(r); }

    /** 새 알림. 같은 묶음의 줄을 덮는다 */
    public void add(Alert a, long now) {
        synchronized (this) {
            String key = key(a.ext(), a.tag() == null ? "\n" + seq++ : a.tag());
            Row old = remove(key);
            boolean post = a.agent() != null && !shown;
            if (old != null && old.posted() && !post) phone.cancel(key);
            if (post) phone.post(key, a);
            rows.add(0, new Row(key, a, now, post));
            while (rows.size() > MAX) gone(rows.remove(rows.size() - 1));
        }
        changed();
    }

    /** 확장이 제 묶음의 줄을 거둔다 ({@code pocketop-ext clear}). 없으면 false */
    public boolean clear(String ext, String tag) { return out(key(ext, tag)) != null; }

    /** 줄을 누름: 빼고 돌려준다. 그새 빠졌으면 null */
    public Row take(String key) { return out(key); }

    /** 사람이 그 확장의 알림을 껐다: 그 확장의 줄을 모두 뺀다 */
    public void drop(String ext) {
        boolean any = false;
        synchronized (this) {
            for (Row r : List.copyOf(rows)) if (r.alert().ext().equals(ext)) { rows.remove(r); gone(r); any = true; }
        }
        if (any) changed();
    }

    /** 보일 줄들, 최근 것이 위 */
    public synchronized List<Row> rows() { return List.copyOf(rows); }

    private Row out(String key) {
        Row r;
        synchronized (this) {
            r = remove(key);
            if (r != null) gone(r);
        }
        if (r != null) changed();
        return r;
    }

    private Row remove(String key) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).key().equals(key)) return rows.remove(i);
        return null;
    }

    private void gone(Row r) { if (r.posted()) phone.cancel(r.key()); }

    private void changed() { for (Runnable r : observers) r.run(); }

    /** 확장의 id 에는 빗금이 없다 */
    private static String key(String ext, String tag) { return ext + "/" + tag; }

    // ================= 한 줄의 글 =================
    /** 얼마 전: 0 방금, 1~59 분, 60 넘으면 시간 (분 단위, 줄은 분마다 고친다) */
    public static long minutes(long at, long now) { return Math.max(0, now - at) / 60_000; }
}
