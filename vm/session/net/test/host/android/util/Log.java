package android.util;

/** 안드로이드의 로그 자리: 표준 오류로 */
public final class Log {
    private Log() { }

    private static int say(String tag, String text, Throwable t) {
        System.err.println(tag + ": " + text + (t == null ? "" : ": " + t));
        return 0;
    }

    public static int i(String tag, String text) { return say(tag, text, null); }
    public static int w(String tag, String text) { return say(tag, text, null); }
    public static int w(String tag, String text, Throwable t) { return say(tag, text, t); }
    public static int e(String tag, String text, Throwable t) { return say(tag, text, t); }
}
