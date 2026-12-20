package io.github.gjaku1031.pocketop.update;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 저장소가 공개돼 업데이트 토큰이 필요 없어지면 지울지 묻는다. 쓰지 않는 비밀값을 폰에 남기지 않게.
 * 급하지 않아 조용한 권유로 둔다.
 * 나중에를 누르면 앱이 다시 뜰 때까지 묻지 않는다. 그동안은 설정의 토큰 줄이 알린다. 메인 스레드 전용.
 */
public final class TokenOffer {
    static final String KEY = "update-token-unneeded";

    private final Updater updater;
    private final BiConsumer<PocketopRequest, Consumer<Outcome>> ask;
    private boolean asked;

    /**
     * 권유를 만든다. 만들 때 updater 의 바뀜을 듣기 시작한다 (떼지 않는다: 프로세스만큼 산다).
     *
     * @param updater 토큰이 필요 없어졌는지 알려 줄 쪽
     * @param ask     알림에 세운다. 답은 메인 스레드로
     */
    public TokenOffer(Updater updater, BiConsumer<PocketopRequest, Consumer<Outcome>> ask) {
        this.updater = updater;
        this.ask = ask;
        updater.addObserver(this::changed);
    }

    private void changed() {
        if (asked || !updater.tokenUnneeded()) return;
        asked = true;
        ask.accept(PocketopRequest.offer(KEY, Texts.get(R.string.token_unneeded_title), Texts.get(R.string.token_unneeded_text), Texts.get(R.string.settings_token_clear), null),
                o -> { if (o == Outcome.ALLOWED && updater.tokenUnneeded()) updater.clearToken(); });
    }
}
