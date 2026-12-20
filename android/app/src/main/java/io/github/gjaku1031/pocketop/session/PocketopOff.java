package io.github.gjaku1031.pocketop.session;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 꺼둠 표시 (#496, 용어집): 종료 타일로 Pocketop 을 껐다. 있는 동안 감시 작업·재부팅·업데이트 자동 시작이 Pocketop 을 띄우지 않는다
 * ({@link Watchdog}). Pocketop 화면이 열리면(앱 아이콘·최근 앱·어느 길로든, {@code PocketopActivity.onCreate}) 푼다.
 * 자동 시작 설정({@code PocketopSettings.autoStart})과 따로 둔다: 사용자 설정을 덮지 않게. Pocketop 설정 저장소("pocketop")와도 다른 파일이다
 * (설정 내보내기·가져오기에 섞이지 않게). 종료 때 남은 알림의 단추(페어링 코드)를 눌러도 아무것도 하지 않는다 (PairingReceiver).
 */
public final class PocketopOff {
    private PocketopOff() { }

    private static final String PREFS = "pocketop-off", OFF = "off";

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    public static boolean isOff(Context c) { return prefs(c).getBoolean(OFF, false); }

    /** 바로 디스크에 쓴다 (commit): 종료 타일은 곧 프로세스를 내려 apply 의 뒤늦은 쓰기를 잃을 수 있다 */
    @android.annotation.SuppressLint("ApplySharedPref")
    public static void set(Context c, boolean off) { prefs(c).edit().putBoolean(OFF, off).commit(); }
}
