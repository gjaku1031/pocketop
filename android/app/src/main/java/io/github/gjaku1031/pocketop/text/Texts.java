package io.github.gjaku1031.pocketop.text;

import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;

import java.util.Locale;

/**
 * 사용자에게 보이는 글 꺼내기 (#10): {@code Texts.get(R.string.home_moonlight)}, 끼울 값이 있으면 {@code Texts.get(R.string.usage_shell, why)}.
 * 화면 글 대부분을 Context 없는 코드(타일·머리줄·사용량 줄)가 만들어서, 앱이 켜질 때 한 번 붙인 원천에서 꺼낸다.
 * 언어는 설정에서 고르고, '기기 따라' 면 안드로이드가 고른다: 기기 언어 목록에서 영어·한국어 가운데 먼저 나오는 것, 둘 다 없으면 영어.
 * <p>
 * 꺼낸 글을 static 에 담아 두지 않는다: 앱이 켜진 채 기기 언어가 바뀌면 옛 언어로 남는다. 그릴 때마다 꺼낸다.
 * <p>
 * <b>터미널 글은 영어만</b> (기획서 결정 128): 명령줄({@code pocketop}·adb·원격 통로)의 답·도움말·오류는 언어 설정과 상관없이 영어다.
 * 명령을 도는 스레드를 {@link #inTerminal} 으로 감싸면 그 안에서 꺼내는 글이 영어 벌이 된다. 그 안에서 폰 화면에 보일 글(허용 창·비밀값 창·알림)을
 * 만들 때는 {@link #onPhone} 으로 다시 앱의 언어로 돌린다. 다른 스레드(화면·작업 스레드)는 늘 앱의 언어다.
 */
public final class Texts {
    /** 글이 나오는 곳: 앱에서는 리소스, 단위 시험에서는 res 의 XML */
    public interface Source { String get(int id, Object... args); }

    private static volatile Source source;
    /** 터미널 글의 원천 (늘 영어). 없으면 {@link #source} */
    private static volatile Source english;
    /** 이 스레드가 터미널에 낼 글을 만드는 중인가 */
    private static final ThreadLocal<Boolean> TERMINAL = new ThreadLocal<>();

    /** 감싸서 돌 일 */
    public interface Work<T, E extends Exception> { T run() throws E; }

    private Texts() { }

    /**
     * 프로세스마다 한 번 ({@code PocketopApp.onCreate}), 그리고 설정의 언어가 바뀔 때.
     * @param language "auto"(기기 따라) 또는 언어 ({@code PocketopSettings.LANGUAGE})
     */
    public static void init(Context app, String language) {
        Context c = app;   // 앱 Context 의 리소스는 기기 언어가 바뀌면 안드로이드가 바꿔 준다
        if (!language.equals("auto")) {
            Configuration conf = new Configuration(app.getResources().getConfiguration());
            conf.setLocale(Locale.forLanguageTag(language));
            c = app.createConfigurationContext(conf);
        }
        Context from = c;
        use((id, args) -> args.length == 0 ? from.getString(id) : from.getString(id, args));
        Configuration en = new Configuration(app.getResources().getConfiguration());
        en.setLocale(Locale.ENGLISH);
        Context term = app.createConfigurationContext(en);
        useTerminal((id, args) -> args.length == 0 ? term.getString(id) : term.getString(id, args));
    }

    public static void use(Source s) { source = s; }

    /** @param s 터미널 글의 원천 (영어 벌). 단위 시험은 res/values 의 XML */
    public static void useTerminal(Source s) { english = s; }

    /**
     * 터미널에 낼 글을 만드는 일: 그 안에서 꺼내는 글은 영어다 (명령 코어의 화면 밖 입구가 부른다).
     * @param w 할 일
     * @return 그 일의 값
     */
    public static <T, E extends Exception> T inTerminal(Work<T, E> w) throws E { return with(Boolean.TRUE, w); }

    /**
     * {@link #inTerminal} 안에서 폰 화면에 보일 글을 만드는 일: 그 안에서는 다시 앱의 언어다.
     * @param w 할 일
     * @return 그 일의 값
     */
    public static <T, E extends Exception> T onPhone(Work<T, E> w) throws E { return with(Boolean.FALSE, w); }

    /** @return 이 스레드가 지금 터미널 글을 만드는 중인가 */
    public static boolean terminal() { return Boolean.TRUE.equals(TERMINAL.get()); }

    private static <T, E extends Exception> T with(Boolean mode, Work<T, E> w) throws E {
        Boolean before = TERMINAL.get();
        TERMINAL.set(mode);
        try { return w.run(); } finally { TERMINAL.set(before); }
    }

    public static String get(@StringRes int id, Object... args) {
        Source s = terminal() && english != null ? english : source;
        if (s == null) throw new IllegalStateException("Texts.init 전에 글을 꺼냄 (PocketopApp 이 없는 프로세스)");
        return s.get(id, args);
    }

    /** 지금 글의 언어: 요일 이름처럼 자바가 아는 글을 같은 언어로 쓸 때 */
    public static Locale locale() { return Locale.forLanguageTag(get(R.string.language_tag)); }
}
