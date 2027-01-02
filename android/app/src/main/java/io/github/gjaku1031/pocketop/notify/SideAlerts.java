package io.github.gjaku1031.pocketop.notify;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 폰 화면 오른쪽 칸의 알림 목록 (앱 위젯 {@code pocketop/alerts}). 우분투의 프로그램이 보낸 알림을 메모리에만 쥔다:
 * 남이 쓴 글이라 파일과 로그에 남기지 않고 (ADR-0063 결정 3), 앱을 다시 켜면 빈 채로 시작한다. 지난 알림과 섞지 않는다.
 * <ul>
 * <li>줄의 열쇠는 보낸 쪽과 묶음이다. 같은 묶음은 한 줄이고 새 것이 덮으며 맨 위로 온다. 묶음이 없으면 알림마다 한 줄.</li>
 * <li>{@link #MAX} 줄까지, 최근 것이 위. 넘치면 가장 오래된 줄이 빠진다.</li>
 * <li>줄이 빠지는 길: 누름({@link #take}, 폰의 알림을 눌렀으면 {@link #tapped}), 보낸 쪽이 거둠({@link #clear}), 넘침.</li>
 * </ul>
 * 폰의 알림창에 띄우는 일은 여기서 하지 않는다 (알림의 입구 {@code pocketop notify} 가 한다, 결정 111).
 * 안드로이드 API 를 쓰지 않는다 (단위 시험). 아무 스레드에서: 알림은 소켓의 스레드에서, 누름은 메인에서 온다.
 */
public final class SideAlerts {
    /** 보일 줄의 수 (예전 Pocketop 의 AgentBoard.MAX_ROWS) */
    public static final int MAX = 8;
    /** 줄의 그림이 드는 네모의 한 변 (점). 글 두 줄의 높이쯤이고, 줄은 이 크기 그대로 그린다 */
    public static final int ICON = 96;

    /** 프로세스에 하나인 목록 ({@link #get}) */
    private static SideAlerts instance;

    /**
     * 오른쪽 칸의 알림 목록. 처음 부를 때 만든다. 아무 스레드에서.
     *
     * @return 프로세스에 하나인 목록
     */
    public static synchronized SideAlerts get() {
        if (instance == null) instance = new SideAlerts();
        return instance;
    }

    /**
     * 알림 하나. 글은 이미 다듬은 것이다 (제어 문자를 지우고 길이를 자름).
     *
     * @param from  보낸 쪽의 이름. 묶음이 이 안에서만 같다
     * @param tag   묶음. 적지 않았으면 null 이고, 그런 알림은 저마다 한 줄이다
     * @param title 적지 않았으면 빈 글
     * @param text  글
     * @param icon  보낸 쪽이 붙인 그림, {@link #ICON} 안으로 맞춘 것. 없으면 null
     * @param tap   누르면 우분투에서 돌릴 명령. 없으면 null
     * @param shown 같이 띄운 폰 알림의 번호. 띄우지 않았으면(묶임, 채널을 끔) 0
     */
    public record Alert(String from, String tag, String title, String text, Picture icon, String tap, int shown) { }

    /**
     * 줄 하나.
     *
     * @param key   줄의 열쇠 ({@link #take} 에 넘긴다)
     * @param alert 알림
     * @param at    온 때 (벽시계 ms)
     */
    public record Row(String key, Alert alert, long at) { }

    /** 최근 것이 앞 */
    private final List<Row> rows = new ArrayList<>();
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private long seq;

    /**
     * 줄이 바뀔 때 부를 것을 단다 (폰 화면의 알림 칸).
     *
     * @param r 줄이 바뀌면 부를 것. 부르는 스레드는 정하지 않는다
     */
    public void addObserver(Runnable r) { observers.add(r); }

    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r {@link #addObserver} 로 단 것
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 새 알림. 같은 묶음의 줄을 덮는다.
     *
     * @param a   알림
     * @param now 지금 (벽시계 ms)
     */
    public void add(Alert a, long now) {
        synchronized (this) {
            String key = key(a.from(), a.tag() == null ? "\n" + seq++ : a.tag());
            remove(key);
            rows.add(0, new Row(key, a, now));
            while (rows.size() > MAX) rows.remove(rows.size() - 1);
        }
        changed();
    }

    /**
     * 보낸 쪽이 제 묶음의 줄을 거둔다.
     *
     * @param from 보낸 쪽
     * @param tag  묶음
     * @return 거둔 줄이 있었다
     */
    public boolean clear(String from, String tag) { return out(key(from, tag)) != null; }

    /**
     * 줄을 누름: 빼고 돌려준다.
     *
     * @param key 줄의 열쇠
     * @return 뺀 줄. 그새 빠졌으면 null
     */
    public Row take(String key) { return out(key); }

    /**
     * 명령이 달린 폰 알림을 눌렀다: 같이 들어온 줄을 뺀다. 그새 같은 묶음의 새 알림이 덮은 줄은 남는다.
     *
     * @param shown 폰 알림의 번호 (1 이상)
     */
    public void tapped(int shown) { for (Row r : rows()) if (r.alert().shown() == shown) take(r.key()); }

    /**
     * 지금 보일 줄들의 사본 (아무 스레드에서).
     *
     * @return 보일 줄들, 최근 것이 위
     */
    public synchronized List<Row> rows() { return List.copyOf(rows); }

    private Row out(String key) {
        Row r;
        synchronized (this) { r = remove(key); }
        if (r != null) changed();
        return r;
    }

    private Row remove(String key) {
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).key().equals(key)) return rows.remove(i);
        return null;
    }

    private void changed() { for (Runnable r : observers) r.run(); }

    /** 보낸 쪽의 이름과 묶음 사이에 줄바꿈: 이름에는 줄바꿈이 없다 */
    private static String key(String from, String tag) { return from + "\n" + tag; }

    // ================= 한 줄의 글 =================
    /**
     * 얼마 전인가.
     *
     * @param at  온 때 (ms)
     * @param now 지금 (ms)
     * @return 지난 분: 0 방금, 1~59 분, 60 넘으면 시간 (줄은 분마다 고친다)
     */
    public static long minutes(long at, long now) { return Math.max(0, now - at) / 60_000; }
}
