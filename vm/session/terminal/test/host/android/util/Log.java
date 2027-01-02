package android.util;

/** 시험대의 로그: 표준 오류로 */
public final class Log {
    private Log() { }

    private static int say(String level, String tag, String text, Throwable e) {
        System.err.println(level + " " + tag + ": " + text + (e == null ? "" : ": " + e));
        return 0;
    }

    public static int d(String tag, String text) { return 0; }
    public static int i(String tag, String text) { return say("I", tag, text, null); }
    public static int i(String tag, String text, Throwable e) { return say("I", tag, text, e); }
    public static int w(String tag, String text) { return say("W", tag, text, null); }
    public static int w(String tag, String text, Throwable e) { return say("W", tag, text, e); }
    public static int e(String tag, String text) { return say("E", tag, text, null); }
    public static int e(String tag, String text, Throwable e) { return say("E", tag, text, e); }

    public static String getStackTraceString(Throwable e) { return String.valueOf(e); }
}
