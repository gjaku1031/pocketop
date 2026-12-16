package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Set;
import java.util.concurrent.Executor;

/**
 * 앱 0.5.4 까지 앱이 깔던 Chrome 을 쓰던 사람에게 확장 {@code chrome} 을 한 번 권한다 (#187).
 * 확장은 사람이 동의해야 깔린다: 앱이 몰래 깔지 않는다. 깔지 않아도 쓰던 Chrome 은 그대로 돈다
 * (실행기가 바뀌어 메뉴의 항목이 다시 생기지 않을 뿐이다). 잠깐 쓰는 다리다: 0.6 에서 뺀다.
 */
public final class ChromeMove {
    public static final String ID = "chrome";
    private static final String KEY = "chrome-move", DONE = "chrome-moved";

    public interface Port {
        /** 우분투에 Chrome 이 깔려 있다 */
        boolean chromeThere();
        /** 이미 권해서 답을 받았다 */
        boolean answered();
        void keepAnswered();
        /** 공식 목록의 그 확장. 없거나 아직 목록을 받지 않았으면 null */
        CatalogOffers offer();
    }

    private final Port port;
    private final Extensions extensions;
    private final Notices notices;
    /** 파일을 보고 설치를 기다린다: 한 줄로 */
    private final Executor io;
    private boolean asking;

    public ChromeMove(Port port, Extensions extensions, Notices notices, Executor io) {
        this.port = port;
        this.extensions = extensions;
        this.notices = notices;
        this.io = io;
    }

    /** 할 일이 있는지 본다. 앱이 뜰 때, 화면이 보일 때. 아무 스레드에서 */
    public void look() { io.execute(this::step); }

    private void step() {
        if (extensions.installed().get(ID) != null) {   // 마켓에서 깔았거나 깔고 있다: 권하던 것을 거둔다
            notices.withdraw(KEY);
            return;
        }
        if (asking || port.answered() || !port.chromeThere() || port.offer() == null) return;
        asking = true;
        notices.post(PocketopRequest.offer(KEY, Texts.get(R.string.chrome_move_title), Texts.get(R.string.chrome_move_body), Texts.get(R.string.chrome_move_yes), Texts.get(R.string.chrome_move_no)),
                a -> io.execute(() -> answered(a.outcome())));
    }

    private void answered(Outcome o) {
        asking = false;
        if (o != Outcome.ALLOWED && o != Outcome.DENIED) return;   // 답이 아니다: 다음에 다시 묻는다
        port.keepAnswered();
        CatalogOffers choice = o == Outcome.ALLOWED ? port.offer() : null;
        if (choice == null) return;
        Extensions.Result r = extensions.install(choice, Set.of());
        notices.post(PocketopRequest.act(DONE, r.title(), String.join("\n", r.lines()), Texts.get(R.string.page_ok)), a -> { });
    }
}
