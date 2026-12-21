package io.github.gjaku1031.pocketop.clip;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.connectrace.ClipDoor;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * Pocketop 이 뒤에 있는 동안 폰의 다른 앱에서 복사한 글을 받는 판단 (ADR-0079). 안드로이드는 앞에 있는 앱에게만 클립보드를 읽히는데,
 * '다른 앱을 열어도 모니터로' 를 켜 두면 Pocketop 으로 돌아오지 않고 모니터에 붙일 수 있다. 그 틈만 셸의 상주에게서 듣는다.
 * 실제로 붙는 것은 {@link Door} 뒤다 ({@link ShellClipWatch}). 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드에서만 부른다
 * ({@link #state} 는 아무 스레드). 로그에는 글 내용을 쓰지 않는다.
 */
@NotShown("로그")
public final class ClipAway {
    /** 다시 붙기까지: 못 붙을 때마다 두 배로, 듣기 시작하면 처음으로 */
    static final long RETRY_MS = 3_000, RETRY_MAX_MS = 60_000;

    /** 듣기가 마지막에 어땠나 */
    public enum State {
        /** 아직 해 본 적이 없다 */
        UNTRIED,
        /** 듣는다 */
        OK,
        /** 상주에 닿지 못했다 (떠 있지 않다, 앞 판의 것이다) */
        NO_HELPER,
        /** 상주는 있는데 안드로이드가 클립보드를 읽히지 않는다 */
        REFUSED;

        /**
         * 다른 앱에서 복사한 글을 바로 받지 못하는 까닭 (화면과 명령에 보인다).
         *
         * @param monitorHz 모니터 주사율 설정: 60 이면 듣는 상주를 띄우지 않는다
         * @return 까닭 한 줄, 되거나 아직 모르면 null
         */
        public String why(int monitorHz) {
            switch (this) {
                case NO_HELPER: return Texts.get(monitorHz == PocketopSettings.MONITOR_HZ_OFF ? R.string.clip_away_hz60 : R.string.clip_away_no_helper);
                case REFUSED: return Texts.get(R.string.clip_away_refused);
                default: return null;
            }
        }
    }

    /** 연결 하나. 메인 스레드에서 온다 */
    interface Events {
        /** 상주가 듣기 시작했다 */
        void ready();
        /** 새 글 */
        void text(String text);
        /** 보내지 않은 글이 있다 */
        void skipped(ClipDoor.Skip why);
        /** 붙지 못했거나 끊겼다. 한 번만 온다 */
        void ended(ClipDoor.WatchEnd end);
    }

    /** 상주에 붙는 길 */
    interface Door {
        /** 붙기 시작한다. 돌려준 것을 부르면 끊는다 */
        Runnable open(Events events);
    }

    /** 받은 글이 가는 곳 */
    interface Out {
        void text(String text);
        /** 상주에게도 글이 보여야 하나: 앱이 마지막으로 본 폰 클립보드에 글이 있었고, 폰이 잠겨 있지 않다 (잠긴 동안은 안드로이드가 누구에게도 비었다고 답한다) */
        boolean expectsText();
        void log(String line);
    }

    /** 다시 붙기의 시계. 하나만 걸린다 */
    interface Timer {
        void set(long delayMs, Runnable r);
        void cancel();
    }

    private final Door door;
    private final Out out;
    private final Timer timer;
    private boolean wanted;
    /** 지금 연결을 끊는 것 (없으면 null) */
    private Runnable close;
    /** 연결마다 하나씩 는다: 끊은 연결에서 늦게 온 것을 버린다 */
    private int turn;
    private long retryMs = RETRY_MS;
    private String lastEnd;
    /** 상주가 클립보드에 든 것을 한 번이라도 보았다: 그 뒤로 비어 보이면 정말 빈 것이다 (안드로이드는 한참 지난 글을 스스로 지운다) */
    private boolean seen;
    private volatile State state = State.UNTRIED;

    ClipAway(Door door, Out out, Timer timer) {
        this.door = door;
        this.out = out;
        this.timer = timer;
    }

    State state() { return state; }

    /** 들어야 하는가. 바뀔 때만 붙거나 끊는다 */
    void want(boolean now) {
        if (now == wanted) return;
        wanted = now;
        if (now) { retryMs = RETRY_MS; open(); return; }
        turn++;
        timer.cancel();
        if (close != null) close.run();
        close = null;
    }

    private void open() {
        int mine = ++turn;
        close = door.open(new Events() {
            private boolean late() { return mine != turn; }

            @Override public void ready() {
                if (late()) return;
                retryMs = RETRY_MS;
                lastEnd = null;
                state = State.OK;
                out.log("뒤에 있는 동안 폰 클립보드 듣기 시작");
            }

            @Override public void text(String text) {
                if (late()) return;
                state = State.OK;
                seen = true;
                out.text(text);
            }

            @Override public void skipped(ClipDoor.Skip why) {
                if (late()) return;
                if (why != ClipDoor.Skip.NONE) { seen = true; state = State.OK; }
                switch (why) {
                    case SECRET: out.log("비밀로 표시된 글: Pocketop 이 앞에 올 때 옮긴다"); break;
                    case BIG: out.log("너무 큰 글: 옮기지 않음"); break;
                    default:
                        // 읽을 수 없는 쪽에도 안드로이드는 비었다고 답한다: 앱이 글을 보았는데 비었다면 읽히지 않는 것으로 본다. 다음 글이 오면 OK 로 돌아온다
                        if (seen || !out.expectsText()) return;
                        state = State.REFUSED;
                        out.log("상주에게는 폰 클립보드가 비어 보임: 안드로이드가 셸에 읽히지 않는 것으로 봄");
                }
            }

            @Override public void ended(ClipDoor.WatchEnd end) {
                if (late()) return;
                close = null;
                state = end.refused() ? State.REFUSED : State.NO_HELPER;
                // 못 붙는 동안 같은 줄이 쌓이지 않게: 바뀔 때만
                if (!end.why().equals(lastEnd)) out.log("뒤에 있는 동안 폰 클립보드를 듣지 못함: " + end.why());
                lastEnd = end.why();
                timer.set(retryMs, () -> { if (wanted) open(); });
                retryMs = Math.min(RETRY_MAX_MS, retryMs * 2);
            }
        });
    }
}
