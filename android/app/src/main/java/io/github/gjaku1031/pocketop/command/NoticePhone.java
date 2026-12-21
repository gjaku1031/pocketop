package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * 명령 코어가 사람에게 묻는 길({@link Phone})을 Pocketop 알림에 잇는다. 부른 스레드가 답을 기다린다.
 * 포트를 정한 명령 층에 둔다: 알림(기능)은 명령을 모른다 (docs/layers.md 꼴 4)
 */
public final class NoticePhone implements Phone {
    private final Notices notices;

    /**
     * 알림 묶음 위에 폰 모달로 묻는 길을 만든다.
     *
     * @param notices Pocketop 알림 (요청의 줄)
     */
    public NoticePhone(Notices notices) { this.notices = notices; }

    @Override public boolean approve(String title, String message) throws InterruptedException, IOException {
        Outcome o = notices.ask(PocketopRequest.approve(title, message), WAIT_MS).outcome();
        // 부른 쪽이 사용자에게 할 일을 말해 줄 수 있게 까닭을 가른다
        if (o == Outcome.NO_LOCK) throw new ShownFailure(Texts.get(R.string.notice_no_lock_text));
        return o == Outcome.ALLOWED;
    }

    @Override public char[] secret(String title, String hint) throws InterruptedException {
        return notices.ask(PocketopRequest.secret(title, Texts.onPhone(() -> Texts.get(R.string.notice_secret_text)), hint), WAIT_MS).secret();   // 폰 화면의 글 (결정 128)
    }

    private static final long WAIT_MS = TimeUnit.MINUTES.toMillis(WAIT_MINUTES);
}
