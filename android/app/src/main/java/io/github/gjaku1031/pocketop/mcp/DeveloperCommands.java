package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.command.Grade;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 개발자 옵션 스위치 (#15, 결정 35·93). 켜기는 위험한 명령이라 어느 입구로 와도 본인 확인을 지난다.
 * 그 안의 '생체 확인 건너뛰기' 는 명령으로 두지 않는다: 에이전트가 제 관문을 여는 길이 된다.
 * 개발자 옵션을 켜면 서버의 에이전트도 Pocketop 을 쓰고 우분투의 Claude Code 에 MCP 가 들어간다 (#210, {@link McpLink}): 켤 때 폰 모달에 그 경고를 보인다.
 */
public final class DeveloperCommands {
    public interface Port {
        void set(boolean on);
        boolean on();
    }

    private DeveloperCommands() { }

    public static void add(Commands cs, Port port) {
        cs.add(Command.of("developer_on", Texts.get(R.string.developer_on_title)).grade(Grade.SCREEN)
                .desc(Texts.get(R.string.developer_on_desc))
                .dangerous()
                .inTurn()
                .warn(call -> Texts.get(R.string.server_agents_warn))
                .body(call -> { port.set(true); return Reply.ok(Texts.get(R.string.developer_on_done)); }));
        cs.add(Command.of("developer_off", Texts.get(R.string.developer_off_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.developer_off_desc))
                .inTurn()
                .body(call -> { port.set(false); return Reply.ok(Texts.get(R.string.developer_off_done)); }));
    }
}
