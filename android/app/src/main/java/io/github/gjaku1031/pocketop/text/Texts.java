package io.github.gjaku1031.pocketop.text;

import android.content.Context;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;

import java.util.Locale;

/**
 * 사용자에게 보이는 글 꺼내기 (#10): {@code Texts.get(R.string.home_moonlight)}, 끼울 값이 있으면 {@code Texts.get(R.string.usage_shell, why)}.
 * 화면 글 대부분을 Context 없는 코드(타일·머리줄·사용량 줄)가 만들어서, 앱이 켜질 때 한 번 붙인 원천에서 꺼낸다.
 * 언어는 안드로이드가 고른다: 기기 언어 목록에서 영어·한국어 가운데 먼저 나오는 것, 둘 다 없으면 영어.
 * <p>
 * 꺼낸 글을 static 에 담아 두지 않는다: 앱이 켜진 채 기기 언어가 바뀌면 옛 언어로 남는다. 그릴 때마다 꺼낸다.
 */
public final class Texts {
    /** 글이 나오는 곳: 앱에서는 리소스, 단위 시험에서는 res 의 XML */
    public interface Source { String get(int id, Object... args); }

    private static volatile Source source;

    private Texts() { }

    /** 프로세스마다 한 번 ({@code DeckApp.onCreate}) */
    public static void init(Context app) {
        // 앱 Context 의 리소스는 기기 언어가 바뀌면 안드로이드가 바꿔 준다
        use((id, args) -> args.length == 0 ? app.getString(id) : app.getString(id, args));
    }

    public static void use(Source s) { source = s; }

    public static String get(@StringRes int id, Object... args) {
        Source s = source;
        if (s == null) throw new IllegalStateException("Texts.init 전에 글을 꺼냄 (DeckApp 이 없는 프로세스)");
        return s.get(id, args);
    }

    /** 지금 글의 언어: 요일 이름처럼 자바가 아는 글을 같은 언어로 쓸 때 */
    public static Locale locale() { return Locale.forLanguageTag(get(R.string.language_tag)); }
}
