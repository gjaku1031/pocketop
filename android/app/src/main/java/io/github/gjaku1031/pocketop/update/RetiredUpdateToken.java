package io.github.gjaku1031.pocketop.update;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.security.KeyStore;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 앞 판의 업데이트 토큰을 지운다 (결정 132: 저장소가 공개돼 업데이트는 토큰 없이 받는다).
 * 0.5.x 는 GitHub 토큰을 Android Keystore 의 AES 열쇠로 암호화해 저장소 {@value #PREFS} 에 두었다.
 * 올라온 폰에서 그 값(암호문·IV·만료일·'필요 없음' 표시)과 Keystore 열쇠를 함께 지운다. 값은 풀지도 찍지도 않는다.
 * 앱이 뜰 때마다 부른다: 남은 것이 없으면 할 일이 없다. 규칙은 {@link Place} 뒤에 두어 단위 시험이 가짜로 돌린다.
 */
public final class RetiredUpdateToken {
    /** 토큰이 있던 앱 전용 저장소 */
    static final String PREFS = "pocketop-update";
    /**
     * 토큰을 잠그던 Keystore 열쇠들: 지금 이름과 이름을 바꾸기 전(0.5.3 이하)의 이름.
     * 옛 이름은 0.5.4·0.5.5 가 토큰을 처음 풀 때 옮기고 지웠으므로, 그 전에 올라와 토큰을 한 번도 풀지 않은 폰에만 남는다
     */
    static final List<String> KEY_ALIASES = List.of("pocketop-update-token", "deck-update-token");
    /** 그 저장소의 열쇠들 (암호문, IV, 만료일, 저장소가 공개돼 필요 없다는 표시) */
    static final List<String> KEYS = List.of("token.data", "token.iv", "token.expiry", "token.unneeded");
    private static final String TAG = "PocketopUpdate";

    /** 토큰이 있던 곳 (운영은 SharedPreferences + AndroidKeyStore, 시험은 가짜) */
    interface Place {
        /**
         * 저장소에 있는 열쇠.
         *
         * @return 열쇠 이름들
         */
        Set<String> stored();

        /**
         * 저장소에서 열쇠를 지운다.
         *
         * @param keys 지울 열쇠
         */
        void remove(Set<String> keys);

        /**
         * Keystore 에 그 열쇠가 있는지.
         *
         * @param alias 열쇠 이름
         * @return 있으면 true
         * @throws Exception Keystore 를 열지 못했다
         */
        boolean hasKey(String alias) throws Exception;

        /**
         * Keystore 에서 그 열쇠를 지운다.
         *
         * @param alias 열쇠 이름
         * @throws Exception 지우지 못했다
         */
        void deleteKey(String alias) throws Exception;
    }

    /** 지운 것 */
    record Swept(boolean values, boolean key) {
        /** @return 무엇이든 지웠으면 true */
        boolean any() { return values || key; }
    }

    private RetiredUpdateToken() { }

    /**
     * 남은 토큰 값과 열쇠를 지운다. Keystore 를 못 열면 값만 지우고 열쇠는 다음에 다시 본다.
     *
     * @param p 토큰이 있던 곳
     * @return 지운 것
     */
    static Swept sweep(Place p) {
        Set<String> left = new HashSet<>(p.stored());
        left.retainAll(KEYS);
        if (!left.isEmpty()) p.remove(left);
        boolean key = false;
        try {
            for (String alias : KEY_ALIASES) {
                if (!p.hasKey(alias)) continue;
                p.deleteKey(alias);
                key = true;
            }
        } catch (Exception e) {
            Log.w(TAG, "앞 판 업데이트 토큰의 Keystore 열쇠를 지우지 못함: " + e.getClass().getSimpleName());
        }
        return new Swept(!left.isEmpty(), key);
    }

    /**
     * 운영: 앱의 저장소와 AndroidKeyStore 에서 지운다. 지웠으면 로그 한 줄 (값은 찍지 않는다). Keystore 를 쓰므로 뒷 스레드에서.
     *
     * @param c 아무 Context
     */
    public static void sweep(Context c) {
        SharedPreferences prefs = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Swept s = sweep(new Place() {
            @Override public Set<String> stored() { return prefs.getAll().keySet(); }

            @Override public void remove(Set<String> keys) {
                SharedPreferences.Editor e = prefs.edit();
                for (String k : keys) e.remove(k);
                e.apply();
            }

            @Override public boolean hasKey(String alias) throws Exception { return keyStore().containsAlias(alias); }

            @Override public void deleteKey(String alias) throws Exception { keyStore().deleteEntry(alias); }
        });
        if (s.any()) Log.i(TAG, "앞 판의 업데이트 토큰을 지움 (저장 값 " + (s.values ? "있었음" : "없었음") + ", Keystore 열쇠 " + (s.key ? "지움" : "없었음") + ")");
    }

    private static KeyStore keyStore() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }
}
