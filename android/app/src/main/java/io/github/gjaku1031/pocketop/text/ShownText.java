package io.github.gjaku1031.pocketop.text;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.log.Masked;

import java.util.List;

/**
 * 보일 글을 글이 아니라 번호로 쥔 것: 막힌 까닭처럼 한 번 정해져 오래 남는 글에 쓴다. 글로 쥐면 켜진 채 언어를 바꿨을 때 옛 언어로 남는다.
 * 보일 때마다 {@link #get} 으로 꺼낸다. 번호와 끼울 값이 같으면 같은 글이다.
 */
public record ShownText(@StringRes int id, List<Object> args) {
    /**
     * 번호와 끼울 값으로 만든다.
     *
     * @param id   글의 리소스 번호
     * @param args 끼울 값 (기기의 이름은 {@link Name} 으로, 다른 ShownText 도 넣을 수 있다: 꺼낼 때 그것도 꺼낸다)
     * @return 보일 때마다 꺼낼 글
     */
    public static ShownText of(@StringRes int id, Object... args) { return new ShownText(id, List.of(args)); }

    /** 끼울 값이 기기의 이름(모니터 등)이다: 화면에는 그대로 보이고 로그에는 두른다. 글 하나가 화면과 로그에 같이 나간다 */
    public record Name(String value) { }

    /**
     * 지금 앱 언어의 글로 꺼낸다 (기기의 이름은 그대로). 화면에 낼 때 쓴다.
     *
     * @return 화면에 보일 글
     */
    public String get() { return Texts.get(id, args.stream().map(a -> a instanceof Name n ? n.value : a instanceof ShownText t ? t.get() : a).toArray()); }

    /** 로그용: 지금 언어의 글. 기기의 이름은 두른다. 화면에 낼 글은 {@link #get} */
    @Override public String toString() { return Texts.get(id, args.stream().map(a -> a instanceof Name n ? Masked.of(n.value) : a instanceof ShownText t ? t.toString() : a).toArray()); }
}
