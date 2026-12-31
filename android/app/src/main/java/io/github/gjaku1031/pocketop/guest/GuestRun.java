package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.function.Supplier;

/**
 * 설치 일꾼에 시킨 일 하나의 끝 ({@link UbuntuSetup#begin}). 끝나면 자리가 비어 다른 일이 바로 시작하고 {@link UbuntuSetup#error} 와
 * 로그는 그 일의 것이 된다: 시킨 쪽은 일꾼이 아니라 이것을 보고 제가 시킨 일이 됐는지 안다. 아무 스레드에서나 읽는다.
 */
public final class GuestRun {
    /** 끝난 모습. 한 번에 갈아 끼워 반쯤 끝난 것이 보이지 않게 */
    private record End(Supplier<String> failure, List<String> log) { }

    private final Supplier<String> refused;
    private volatile End end;

    GuestRun() { this(null); }

    private GuestRun(Supplier<String> refused) { this.refused = refused; }

    /**
     * 시작하지 못한 일.
     *
     * @param why 까닭. 읽을 때마다 부른 스레드의 언어로 꺼낸다
     * @return 돌지 않고 안 된 채로 끝난 일
     */
    public static GuestRun refused(Supplier<String> why) { return new GuestRun(why); }

    /**
     * 끝났다.
     *
     * @param failure 안 된 까닭, 됐으면 null
     * @param log     설치 로그의 줄 (두 언어 줄 그대로)
     */
    void end(Supplier<String> failure, List<String> log) { end = new End(failure, List.copyOf(log)); }

    /**
     * 시작하지 못한 까닭.
     *
     * @return 까닭을 꺼내는 것, 시작했으면 null
     */
    public Supplier<String> refused() { return refused; }

    /**
     * 아직 도는지.
     *
     * @return 도는 중이면 true. 시작하지 못했으면 false
     */
    public boolean running() { return refused == null && end == null; }

    /**
     * 끝난 일이 안 된 까닭. 까닭을 모르는 실패도 null 이 아니다.
     *
     * @return 까닭을 꺼내는 것 (부른 스레드의 언어로). 됐거나 도는 중이면 null
     */
    public Supplier<String> failure() {
        End e = end;
        return refused != null ? refused : e == null ? null : e.failure;
    }

    /**
     * 이 일의 설치 로그 끝.
     *
     * @param lines 몇 줄까지 (1 이상)
     * @return 줄바꿈으로 이은 글 (부른 스레드의 언어로), 아직 돌거나 줄이 없으면 빈 글
     */
    public String logTail(int lines) {
        End e = end;
        if (e == null) return "";
        List<String> tail = e.log.subList(Math.max(0, e.log.size() - lines), e.log.size());
        return String.join("\n", tail.stream().map(GuestRun::shown).collect(java.util.stream.Collectors.toList()));
    }

    /**
     * 두 언어 줄의 가름 (U+001F). 설치 스크립트는 앱이 돌릴 때 {@code 폰의 언어 SEP 영어} 한 줄로 낸다 (guest 의 t·say).
     * 같은 일이라도 터미널로 나가는 줄은 영어, 폰의 설치 화면에 보이는 줄은 폰의 언어 (기획서 결정 128)
     */
    static final char SEP = '\u001f';

    /** @return 두 언어 줄에서 지금 스레드가 볼 쪽. 가름이 없으면 그대로 */
    static String shown(String line) {
        int i = line.indexOf(SEP);
        if (i < 0) return line;
        return Texts.terminal() ? line.substring(i + 1) : line.substring(0, i);
    }
}
