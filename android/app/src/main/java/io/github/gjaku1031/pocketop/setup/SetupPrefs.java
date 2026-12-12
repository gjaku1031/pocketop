package io.github.gjaku1031.pocketop.setup;

import android.content.Context;
import android.content.SharedPreferences;

/** 자동 시작 값 (Deck 설정과 같은 SharedPreferences "deck"). 바꾸는 것은 Claude 가 MCP 로 (#302, 마법사의 안내 쪽은 #303 에서 없앰) */
public final class SetupPrefs {
    private SetupPrefs() { }

    private static final String AUTO_START = "autoStart";

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("deck", Context.MODE_PRIVATE); }

    /**
     * 자동 시작: 폰을 켜거나 Deck 을 업데이트한 뒤, 그리고 Deck 이 꺼진 채 남았을 때 세션을 스스로 띄운다 (#28, #65).
     * 기본은 켬 (마법사가 생기기 전의 동작 그대로). 끄면 Deck 을 열 때만 돈다
     */
    public static boolean autoStart(Context c) { return prefs(c).getBoolean(AUTO_START, true); }
    public static void setAutoStart(Context c, boolean on) { prefs(c).edit().putBoolean(AUTO_START, on).apply(); }
}
