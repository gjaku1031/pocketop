package io.github.gjaku1031.pocketop.media;

import android.content.Context;

/**
 * 카메라·마이크가 앱에 부탁하는 일: 장치를 열기 바로 전에 포그라운드 서비스를 다시 건다 (#420 T1).
 * 서비스는 위 층(조립)의 것이라 이 패키지와 카메라는 그것을 모른다. 앱({@code PocketopApp})이 이 인터페이스를 구현한다 (docs/layers.md 꼴 3).
 */
public interface MediaHost {
    /** 게스트가 폰 카메라·마이크를 연다: 포그라운드 서비스를 다시 걸어 형식(camera|microphone)을 받은 권한대로 단다 */
    void mediaOpening();

    /**
     * {@link #mediaOpening} 을 앱에 부탁한다.
     *
     * @param c 아무 Context (앱의 것을 쓴다)
     */
    static void opening(Context c) { ((MediaHost) c.getApplicationContext()).mediaOpening(); }
}
