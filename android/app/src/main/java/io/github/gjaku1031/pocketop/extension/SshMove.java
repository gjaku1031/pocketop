package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.DeckRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * 앱이 준비해 주던 머신 붙기를 확장 {@code ssh} 로 옮긴다 (#144). 쓰던 우분투에서만 할 일이 있다:
 * 확장이 공식 목록에 있으면 한 번 권하고, 깔려 있으면 앱의 것을 거둔다. 깔리기 전에는 아무것도 거두지 않으므로 그 사이에 잃는 것이 없다.
 * 하던 대로 두는 일(머신 지켜보기를 켠 채로, herdr 로 붙기)은 확장이 깔리면서 앱의 줄을 보고 한다 ({@code extensions/ssh/install.sh}).
 */
public final class SshMove {
    public static final String ID = "ssh";
    private static final String KEY = "ssh-move", DONE = "ssh-moved";

    public interface Port {
        /** 앱이 머신 붙기를 준비해 주는 우분투인가 ({@code LinuxRuntime.herdrHome}) */
        boolean ours();
        /** 이미 권해서 답을 받았다 */
        boolean answered();
        void keepAnswered();
        /** 공식 목록의 그 확장. 없거나 아직 목록을 받지 않았으면 null */
        CatalogOffers offer();
        /** 앱의 것을 거둔다 */
        void withdraw() throws IOException;
    }

    private final Port port;
    private final Extensions extensions;
    private final Notices notices;
    /** 파일을 보고 설치를 기다린다: 한 줄로 */
    private final Executor io;
    private boolean asking;

    public SshMove(Port port, Extensions extensions, Notices notices, Executor io) {
        this.port = port;
        this.extensions = extensions;
        this.notices = notices;
        this.io = io;
    }

    /** 할 일이 있는지 본다. 앱이 뜰 때, 화면이 보일 때, 깔린 확장이 달라졌을 때. 아무 스레드에서 */
    public void look() { io.execute(this::step); }

    private void step() {
        if (!port.ours()) return;
        Records.Entry e = extensions.installed().get(ID);
        if (e != null && e.installed() && !e.onPhone()) {   // 폰에만 있는 것은 아직 우분투에서 돌지 않는다
            notices.withdraw(KEY);
            try {
                port.withdraw();
            } catch (IOException x) {
                Log.w(Extensions.TAG, "머신 붙기를 확장에 넘기지 못함: 다음에 다시 한다", x);
            }
            return;
        }
        if (asking || e != null || port.answered() || port.offer() == null) return;
        asking = true;
        notices.post(DeckRequest.offer(KEY, Texts.get(R.string.ssh_move_title), Texts.get(R.string.ssh_move_body), Texts.get(R.string.ssh_move_yes), Texts.get(R.string.ssh_move_no)),
                a -> io.execute(() -> answered(a.outcome())));
    }

    private void answered(Outcome o) {
        asking = false;
        if (o != Outcome.ALLOWED && o != Outcome.DENIED) return;   // 답이 아니다: 다음에 다시 묻는다
        port.keepAnswered();
        CatalogOffers choice = o == Outcome.ALLOWED ? port.offer() : null;
        if (choice == null) return;
        Extensions.Result r = extensions.install(choice, Set.of());
        notices.post(DeckRequest.act(DONE, r.title(), String.join("\n", r.lines()), Texts.get(R.string.page_ok)), a -> { });
    }
}
