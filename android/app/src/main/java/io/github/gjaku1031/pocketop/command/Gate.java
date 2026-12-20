package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 등급의 문: 이 명령을 이 입구에서 지금 돌려도 되는가. 명령 코어({@code command.Commands#run})가 인자를 보기 전에 한 번 묻는다.
 * 모든 입구가 같은 코어를 지나므로 문도 여기 하나다 — 입구마다 따로 막으면 하나를 빠뜨린 입구가 구멍이 된다
 * (예전 디버그 인텐트의 {@code gui guest reinstall wipe}·{@code gui export <비밀번호>} 가 폰 허용을 건너뛰었다).
 * <ul>
 * <li>설정 화면({@link Entrance#SCREEN}): 사람이 폰 앞에 있다. 등급을 보지 않는다.</li>
 * <li>그 밖의 입구: {@link Grade#ALWAYS} 는 늘, {@link Grade#DEVELOPER}·{@link Grade#PHONE} 은 개발자 옵션이 켜져야,
 *     {@link Grade#SCREEN} 은 늘 막는다. {@link Grade#PHONE} 의 폰 '허용' 은 이 문을 지난 뒤 코어가 묻는다.</li>
 * <li>원격 통로({@link Entrance#REMOTE}): 기본 거부. 서버 허용 표시({@link Command#fromServer})가 있는 명령만 위의 등급대로 지나간다. 나머지는 늘 막는다.</li>
 * <li>adb 에서만 되는 명령({@link Command#adbOnly}): adb 입구 밖(게스트·서버)에서는 {@link Exit#NOT_A_COMMAND} 로 막는다.</li>
 * <li>화면을 빼앗는 명령({@link Command#takesScreen}): 화면 밖 입구마다 {@link ScreenTakeLimit} 의 되풀이 한도. 넘으면 {@link Exit#TOO_OFTEN}.</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다 (GateTest).
 */
public final class Gate {
    /** 개발자 옵션이 켜져 있는가. 입구를 받지만 지금은 모든 입구와 빌드가 같은 스위치를 본다 (debug 빌드도, 사용자 12-20) */
    public interface Developer {
        /**
         * @param from 부른 입구
         * @return 개발자 옵션이 켜진 것으로 볼 때 true. 아무 스레드에서나 불린다
         */
        boolean on(Entrance from);
    }

    /** 시험·도구용: 개발자 옵션이 늘 켜진 것으로 본다. 운영에서 쓰지 않는다 */
    public static final Gate DEVELOPER_ON = new Gate(from -> true);

    private final Developer developer;
    /** 입구마다 화면을 빼앗는 명령의 되풀이 한도 */
    private final java.util.Map<Entrance, ScreenTakeLimit> takes = new java.util.EnumMap<>(Entrance.class);
    private final java.util.function.LongSupplier clock;

    /**
     * 시스템 단조 시계로 등급의 문을 만든다.
     *
     * @param developer 개발자 옵션을 읽는 길. 부를 때마다 읽는다: 켜고 끄면 다음 부름부터 바로 따른다
     */
    public Gate(Developer developer) { this(developer, () -> System.nanoTime() / 1_000_000); }

    /**
     * 시계를 골라 등급의 문을 만든다 (시험).
     *
     * @param developer 개발자 옵션을 읽는 길
     * @param clock     단조 시계 (ms, 되풀이 한도)
     */
    public Gate(Developer developer, java.util.function.LongSupplier clock) { this.developer = developer; this.clock = clock; }

    /**
     * @param c    부르려는 명령
     * @param from 들어온 입구
     * @return 막으면 그 답 (끝과 까닭·할 일, 앱의 언어), 지나가면 null
     */
    public Reply refuse(Command c, Entrance from) {
        if (from == Entrance.SCREEN) return null;
        Grade g = c.grade();
        if (g == null || !g.onCommandLine()) return Reply.fail(NotCommands.why(c.cli()), Exit.NOT_A_COMMAND);
        // 원격 통로: 기본 거부, 허용 표시가 있는 명령만 (docs/REMOTE.md). 등급과 상관없이 먼저 거절한다
        if (from == Entrance.REMOTE && !c.isFromServer()) return Reply.fail(Texts.get(R.string.gate_not_from_server, c.cli()), Exit.NOT_FROM_SERVER);
        if (c.isAdbOnly() && from != Entrance.ADB) return Reply.fail(Texts.get(R.string.gate_adb_only, c.cli()), Exit.NOT_A_COMMAND);
        if (g.needsDeveloper() && !developer.on(from)) return Reply.fail(Texts.get(R.string.gate_developer_off, c.cli()), Exit.DEVELOPER_OFF);
        if (c.isTakingScreen()) {
            String busy = takeScreen(from);
            if (busy != null) return Reply.fail(busy, Exit.TOO_OFTEN);
        }
        return null;
    }

    /**
     * 명령 밖에서 화면을 빼앗는 길(게스트의 xdg-open·BROWSER → {@code @pocketop-open})도 같은 되풀이 한도를 탄다 (보안 리뷰 cmd-more).
     * @param from 들어온 입구 (화면 밖이어야 센다)
     * @return 한도를 넘었으면 그 글 (앱의 언어), 지나가면 null
     */
    public String takeScreen(Entrance from) { return from == Entrance.SCREEN ? null : takes(from).take(); }

    /** @return 이 입구의 화면 빼앗기 한도 (처음이면 만든다) */
    private synchronized ScreenTakeLimit takes(Entrance from) { return takes.computeIfAbsent(from, e -> new ScreenTakeLimit(clock)); }

    /**
     * 이 입구에서 개발자 옵션이 켜진 것으로 보는가 (도움말이 지금 부를 수 있는 것을 가를 때). 설정 화면은 늘 켜진 것으로 본다.
     *
     * @param from 부른 입구
     * @return 켜진 것으로 보면 true
     */
    public boolean developerOn(Entrance from) { return from == Entrance.SCREEN || developer.on(from); }
}
