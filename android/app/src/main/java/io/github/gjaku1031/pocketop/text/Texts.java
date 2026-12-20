package io.github.gjaku1031.pocketop.text;

import android.content.Context;
import android.content.res.Configuration;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;

import java.util.Locale;

/**
 * 사용자에게 보이는 글 꺼내기: {@code Texts.get(R.string.home_moonlight)}, 끼울 값이 있으면 {@code Texts.get(R.string.usage_shell, why)}.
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
    /** 글이 나오는 곳: 앱에서는 리소스, 단위 시험에서는 res 의 XML. */
    public interface Source {
        /**
         * 글을 꺼낸다.
         *
         * @param id   R.string 의 번호
         * @param args 글의 자리(%s 등)에 끼울 값
         * @return 끼운 글
         */
        String get(int id, Object... args);
    }

    private static volatile Source source;
    /** 터미널 글의 원천 (늘 영어). 없으면 {@link #source} */
    private static volatile Source english;
    /** 언어마다의 원천 ("en"·"ko"): 설정 검색이 지금 언어가 아닌 글도 찾게 ({@link #inLanguage}) */
    private static volatile java.util.Map<String, Source> languages = java.util.Map.of();
    /** 이 스레드가 {@link #inLanguage} 로 고른 원천 (없으면 null) */
    private static final ThreadLocal<Source> PICKED = new ThreadLocal<>();
    /** 이 스레드가 터미널에 낼 글을 만드는 중인가 */
    private static final ThreadLocal<Boolean> TERMINAL = new ThreadLocal<>();

    /** 감싸서 돌 일. 값을 돌려주고 확인된 예외 하나를 그대로 넘길 수 있다. */
    public interface Work<T, E extends Exception> {
        /**
         * 일을 한다.
         *
         * @return 일의 값
         * @throws E 일이 던진 확인된 예외 (그대로 넘긴다)
         */
        T run() throws E;
    }

    private Texts() { }

    /**
     * 프로세스마다 한 번 ({@code PocketopApp.onCreate}), 그리고 설정의 언어가 바뀔 때.
     * @param app 앱 Context (리소스를 꺼낸다)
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
        java.util.Map<String, Source> all = new java.util.HashMap<>();
        for (String tag : LANGUAGES) {
            Configuration one = new Configuration(app.getResources().getConfiguration());
            one.setLocale(Locale.forLanguageTag(tag));
            Context lc = app.createConfigurationContext(one);
            all.put(tag, (id, args) -> args.length == 0 ? lc.getString(id) : lc.getString(id, args));
        }
        useLanguages(all);
    }

    /** 앱이 가진 글의 언어들 */
    public static final java.util.List<String> LANGUAGES = java.util.List.of("en", "ko");

    /**
     * 언어마다의 원천을 바꾼다. {@link #init} 이 부르고, 단위 시험은 res 의 XML 을 넣는다.
     *
     * @param all 언어 태그("en"·"ko") → 그 언어의 원천
     */
    public static void useLanguages(java.util.Map<String, Source> all) { languages = java.util.Map.copyOf(all); }

    /**
     * 그 언어로 글을 꺼내는 일: 그 안에서 이 스레드가 꺼내는 글은 그 언어다 (설정 검색이 두 언어의 줄을 함께 찾는다).
     * 그 언어의 원천이 없으면 지금 언어 그대로 돈다.
     *
     * @param <T>  일의 값의 형
     * @param <E>  일이 던지는 예외의 형
     * @param tag  언어 태그 ("en"·"ko")
     * @param w    할 일
     * @return 그 일의 값
     * @throws E 그 일이 던진 것
     */
    public static <T, E extends Exception> T inLanguage(String tag, Work<T, E> w) throws E {
        Source before = PICKED.get();
        PICKED.set(languages.get(tag));
        try { return w.run(); } finally { PICKED.set(before); }
    }

    /**
     * 앱의 언어 글의 원천을 바꾼다. {@link #init} 이 부르고, 단위 시험은 res 의 XML 을 넣는다.
     *
     * @param s 글의 원천
     */
    public static void use(Source s) { source = s; }

    /**
     * 터미널 글의 원천을 바꾼다.
     *
     * @param s 터미널 글의 원천 (영어 벌). 단위 시험은 res/values 의 XML
     */
    public static void useTerminal(Source s) { english = s; }

    /**
     * 터미널에 낼 글을 만드는 일: 그 안에서 꺼내는 글은 영어다 (명령 코어의 화면 밖 입구가 부른다).
     * @param <T> 일의 값의 형
     * @param <E> 일이 던지는 예외의 형
     * @param w 할 일
     * @return 그 일의 값
     * @throws E 그 일이 던진 것
     */
    public static <T, E extends Exception> T inTerminal(Work<T, E> w) throws E { return with(Boolean.TRUE, w); }

    /**
     * {@link #inTerminal} 안에서 폰 화면에 보일 글을 만드는 일: 그 안에서는 다시 앱의 언어다.
     * @param <T> 일의 값의 형
     * @param <E> 일이 던지는 예외의 형
     * @param w 할 일
     * @return 그 일의 값
     * @throws E 그 일이 던진 것
     */
    public static <T, E extends Exception> T onPhone(Work<T, E> w) throws E { return with(Boolean.FALSE, w); }

    /**
     * 이 스레드가 지금 터미널 글을 만드는 중인지 ({@link #inTerminal} 안이고 {@link #onPhone} 안이 아님).
     *
     * @return 터미널 글을 만드는 중이면 참
     */
    public static boolean terminal() { return Boolean.TRUE.equals(TERMINAL.get()); }

    /**
     * 다른 스레드(메인 스레드·일꾼)로 넘길 일에 지금 스레드의 글 언어를 싣는다. 터미널 글을 만드는 명령이 메인 스레드에서 상태를 읽어도
     * 그 글이 영어로 나오게 ({@link #inTerminal} 은 스레드마다라 넘긴 쪽에는 따라가지 않는다).
     *
     * @param c 넘길 일
     * @param <T> 답의 형
     * @return 돌 때 지금 스레드의 언어로 도는 일
     */
    public static <T> java.util.concurrent.Callable<T> carry(java.util.concurrent.Callable<T> c) {
        Boolean mode = TERMINAL.get();
        return () -> with(mode, c::call);
    }

    /**
     * {@link #carry(java.util.concurrent.Callable)} 의 답 없는 꼴.
     *
     * @param r 넘길 일
     * @return 돌 때 지금 스레드의 언어로 도는 일
     */
    public static Runnable carry(Runnable r) {
        Boolean mode = TERMINAL.get();
        return () -> with(mode, () -> { r.run(); return null; });
    }

    private static <T, E extends Exception> T with(Boolean mode, Work<T, E> w) throws E {
        Boolean before = TERMINAL.get();
        TERMINAL.set(mode);
        try { return w.run(); } finally { TERMINAL.set(before); }
    }

    /**
     * 글을 꺼낸다. {@link #inTerminal} 안이면 영어, 아니면 앱의 언어다. 아무 스레드에서.
     *
     * @param id   글의 리소스 번호 ({@code R.string.*})
     * @param args 글에 끼울 값 ({@code %1$s} 따위)
     * @return 꺼낸 글
     * @throws IllegalStateException {@link #init} 전이다 (PocketopApp 이 없는 프로세스)
     */
    public static String get(@StringRes int id, Object... args) {
        Source picked = PICKED.get();
        Source s = picked != null ? picked : terminal() && english != null ? english : source;
        if (s == null) throw new IllegalStateException("Texts.init 전에 글을 꺼냄 (PocketopApp 이 없는 프로세스)");
        return s.get(id, args);
    }

    /**
     * 지금 글의 언어: 요일 이름처럼 자바가 아는 글을 같은 언어로 쓸 때
     *
     * @return 지금 앱 글의 로캘 (영어·한국어 가운데 하나)
     */
    public static Locale locale() { return Locale.forLanguageTag(get(R.string.language_tag)); }
}
