package io.github.gjaku1031.pocketop.update;

import android.content.Context;

/**
 * 저장된 GitHub 토큰을 업데이트 밖에서 읽는 길: 저장소가 비공개인 동안 확장 목록도 같은 토큰으로 받는다 (ADR-0013, 기획서 기술 4차).
 * 넣고 지우는 일은 {@link Updater} 만 한다.
 */
public final class SavedToken {
    private SavedToken() { }

    /** 없거나 풀지 못하거나, 저장소가 공개돼 필요 없으면 null. Keystore 를 쓰므로 뒷 스레드에서 */
    public static String read(Context app) {
        UpdateToken t = new UpdateToken(app.getSharedPreferences("pocketop-update", Context.MODE_PRIVATE));
        return t.unneeded() ? null : t.get();
    }
}
