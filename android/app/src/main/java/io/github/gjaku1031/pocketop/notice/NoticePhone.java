package io.github.gjaku1031.pocketop.notice;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.command.Phone;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** 명령 코어가 사람에게 묻는 길을 Pocketop 알림에 잇는다. 부른 스레드가 답을 기다린다 */
public final class NoticePhone implements Phone {
    private final Notices notices;

    public NoticePhone(Notices notices) { this.notices = notices; }

    @Override public boolean approve(String title, String message) throws InterruptedException, IOException {
        Outcome o = notices.ask(PocketopRequest.approve(title, message), WAIT_MS).outcome();
        // 부른 쪽이 사용자에게 할 일을 말해 줄 수 있게 까닭을 가른다
        if (o == Outcome.NO_LOCK) throw new ShownFailure(Texts.get(R.string.notice_no_lock_text));
        return o == Outcome.ALLOWED;
    }

    @Override public char[] secret(String title, String hint) throws InterruptedException {
        return notices.ask(PocketopRequest.secret(title, Texts.get(R.string.notice_secret_text), hint), WAIT_MS).secret();
    }

    private static final long WAIT_MS = TimeUnit.MINUTES.toMillis(WAIT_MINUTES);
}
