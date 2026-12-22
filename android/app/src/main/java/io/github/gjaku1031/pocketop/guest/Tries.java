package io.github.gjaku1031.pocketop.guest;

import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.BuildConfig;

import java.util.function.Supplier;

/**
 * 깔린 우분투를 맞추는 일({@link AfterInstall}) 하나를 이 앱의 판에서 몇 번 해 보았는지. 안 되는 일을 앱이 뜰 때마다 되풀이하지 않게 {@link #MOST} 번에서 그친다.
 * 앱의 판이 오르면 열쇠가 바뀌어 처음부터 센다. 하기 전에 세어 둔다: 도중에 앱이 죽어도 한 번이다
 */
final class Tries {
    /** 앱의 판 하나에서 해 보는 수의 상한 */
    static final int MOST = 3;
    private static final String KEY = "tries-" + BuildConfig.VERSION_CODE;

    private final Supplier<SharedPreferences> store;

    /** @param store 그 일의 설정 저장소. 쓸 때마다 묻는다 (앱이 뜨는 길에서 파일을 읽지 않게) */
    Tries(Supplier<SharedPreferences> store) { this.store = store; }

    /** @return 이 판에서 해 본 수. 센 적이 없으면 0 */
    int count() { return count(0); }

    /**
     * @param none 센 적이 없을 때의 답
     * @return 이 판에서 해 본 수
     */
    int count(int none) { return store.get().getInt(KEY, none); }

    /** @return 이 판에서는 그만둘 만큼 해 보았다 */
    boolean spent() { return count() >= MOST; }

    /** @param n 해 본 수. 하지 못하고 물러났으면 세기 전의 수를 되돌려 적는다 */
    void set(int n) { store.get().edit().putInt(KEY, n).apply(); }

    /** 됐다: 센 것을 지운다 */
    void clear() { store.get().edit().remove(KEY).apply(); }
}
