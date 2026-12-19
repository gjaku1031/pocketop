package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.mcp.Command;
import io.github.gjaku1031.pocketop.mcp.Reply;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 등급의 문: 이 명령을 이 입구에서 지금 돌려도 되는가. 명령 코어({@code mcp.Commands#run})가 인자를 보기 전에 한 번 묻는다.
 * 모든 입구가 같은 코어를 지나므로 문도 여기 하나다 — 입구마다 따로 막으면 하나를 빠뜨린 입구가 구멍이 된다
 * (예전 디버그 인텐트의 {@code gui guest reinstall wipe}·{@code gui export <비밀번호>} 가 폰 허용을 건너뛰었다).
 * <ul>
 * <li>설정 화면({@link Entrance#SCREEN}): 사람이 폰 앞에 있다. 등급을 보지 않는다.</li>
 * <li>그 밖의 입구: {@link Grade#ALWAYS} 는 늘, {@link Grade#DEVELOPER}·{@link Grade#PHONE} 은 개발자 옵션이 켜져야,
 *     {@link Grade#SCREEN} 은 늘 막는다. {@link Grade#PHONE} 의 폰 '허용' 은 이 문을 지난 뒤 코어가 묻는다.</li>
 * <li>MCP 에만 남은 명령({@link Command#isLegacyMcp})은 설정 화면과 MCP 에서만 돈다 (예전 그대로).</li>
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

    /** @param developer 개발자 옵션을 읽는 길. 부를 때마다 읽는다: 켜고 끄면 다음 부름부터 바로 따른다 */
    public Gate(Developer developer) { this.developer = developer; }

    /**
     * @param c    부르려는 명령
     * @param from 들어온 입구
     * @return 막으면 그 답 (끝과 까닭·할 일, 앱의 언어), 지나가면 null
     */
    public Reply refuse(Command c, Entrance from) {
        if (from == Entrance.SCREEN) return null;
        if (c.isLegacyMcp()) return from == Entrance.MCP ? null : unknown(c);
        Grade g = c.grade();
        if (g == null || !g.onCommandLine()) return Reply.fail(NotCommands.why(c.cli()), Exit.NOT_A_COMMAND);
        if (g.needsDeveloper() && !developer.on(from)) return Reply.fail(Texts.get(R.string.gate_developer_off, c.cli()), Exit.DEVELOPER_OFF);
        return null;
    }

    /** @return 개발자 옵션이 켜진 것으로 보는가 (도움말이 지금 부를 수 있는 것을 가를 때) */
    public boolean developerOn(Entrance from) { return from == Entrance.SCREEN || developer.on(from); }

    private static Reply unknown(Command c) { return Reply.fail(Texts.get(R.string.cli_unknown, c.name.replace('_', ' ')), Exit.USAGE); }
}
