package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;

/**
 * 명령 목록을 글로: {@code pocketop help} 의 답과 저장소의 docs/COMMANDS.md. 둘 다 명령의 선언({@link Command})에서만 나온다 —
 * 그래서 도움말과 문서가 코드와 어긋나지 않는다 (CommandsDocTest 가 문서를 견준다).
 * 안드로이드 API 를 쓰지 않는다.
 */
public final class Help {
    /** 도움말과 문서의 등급 차례 */
    private static final Grade[] ORDER = {Grade.ALWAYS, Grade.DEVELOPER, Grade.PHONE};

    private Help() { }

    /**
     * 명령 {@code help [주제]} 를 넣는다. 등급은 늘이다.
     * @param cs 명령 코어 (목록을 그 안에서 읽는다)
     */
    public static void add(Commands cs) {
        cs.add(Command.of("help", Texts.get(R.string.help_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.help_desc))
                .optStr("topic", Texts.get(R.string.help_arg_topic))
                .body(call -> {
                    String topic = call.str("topic");
                    String out = topic.isEmpty() ? all(cs, cs.gate().developerOn(call.entrance()), call.entrance() == Entrance.ADB) : topic(cs, topic);
                    return out == null ? Reply.fail(Texts.get(R.string.cli_unknown, topic), Exit.USAGE) : Reply.ok(out);
                }));
    }

    /** @return 명령줄에 보이는 명령들 (선언 차례). 화면에서만 되는 것은 뺀다 */
    static List<Command> listed(Commands cs) {
        List<Command> out = new ArrayList<>();
        for (Command c : cs.all()) if (c.grade() != null && c.grade().onCommandLine()) out.add(c);
        return out;
    }

    /**
     * 전체 목록: 쓰는 법, 개발자 옵션 상태, 등급마다 명령, 명령 없음, 끝 코드, 읽는 법.
     * @param developer 지금 개발자 옵션이 켜진 것으로 보는가 (그 입구에서)
     * @param adb adb 입구에서 불렀는가 (아니면 adb 에서만 되는 명령은 빼고 보인다)
     * @return 여러 줄 글 (앱의 언어)
     */
    static String all(Commands cs, boolean developer, boolean adb) {
        StringBuilder sb = new StringBuilder(Texts.get(R.string.cli_usage)).append('\n');
        sb.append(Texts.get(developer ? R.string.help_developer_on : R.string.help_developer_off)).append('\n');
        List<Command> cmds = listed(cs);
        int width = 0;
        if (!adb) cmds.removeIf(Command::isAdbOnly);
        for (Command c : cmds) width = Math.max(width, c.usage().length());
        for (Grade g : ORDER) {
            sb.append('\n').append(g.label()).append('\n');
            for (Command c : cmds) {
                if (c.grade() != g) continue;
                sb.append("  ").append(pad(c.usage(), width)).append("  ").append(c.title).append(marks(c)).append('\n');
            }
        }
        sb.append('\n').append(Grade.SCREEN.label()).append('\n');
        for (NotCommands.Item i : NotCommands.ALL) sb.append("  ").append(i.what()).append(" — ").append(i.where()).append('\n');
        sb.append('\n').append(Texts.get(R.string.help_exits)).append('\n');
        for (Exit e : Exit.values()) sb.append("  ").append(e.code).append("  ").append(e.label()).append('\n');
        // 에이전트가 이 글만 읽고 쓸 수 있게: 인자 보기, --json 의 꼴, 등급·표시의 뜻 (ADR-0070, 특정 에이전트의 설정에 아무것도 써넣지 않는다)
        sb.append('\n').append(Texts.get(R.string.help_notes_title)).append('\n');
        for (String line : Texts.get(R.string.help_notes).split("\n")) sb.append("  ").append(line).append('\n');
        return sb.toString().trim();
    }

    /**
     * 한 명령이나 한 묶음의 자세한 글.
     * @param topic 명령 이름({@code settings set}) 이나 묶음({@code settings})
     * @return 글. 그런 명령도 묶음도 없으면 null
     */
    static String topic(Commands cs, String topic) {
        String t = topic.trim().toLowerCase(java.util.Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (Command c : listed(cs)) {
            if (!c.cli().equals(t) && !c.cli().startsWith(t + " ")) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(c.usage()).append('\n').append("  ").append(c.title).append(" · ").append(c.grade().label()).append(marks(c)).append('\n');
            if (!c.description().isEmpty()) sb.append("  ").append(c.description()).append('\n');
            for (Command.Param p : c.params())
                sb.append("    ").append(p.named ? "--" + p.name : p.name).append(p.required ? "" : " " + Texts.get(R.string.help_optional))
                        .append(": ").append(p.description).append(p.choices == null ? "" : " (" + String.join(" | ", p.choices) + ")").append('\n');
        }
        return sb.length() == 0 ? null : sb.toString().trim();
    }

    /** 오래 걸림·예약 표시 (없으면 빈 글) */
    private static String marks(Command c) {
        return c.run() == Command.Run.TASK ? "  [" + Texts.get(R.string.help_long) + "]" : c.run() == Command.Run.SCHEDULED ? "  [" + Texts.get(R.string.help_scheduled) + "]" : "";
    }

    private static String pad(String s, int width) {
        StringBuilder sb = new StringBuilder(s);
        while (sb.length() < width) sb.append(' ');
        return sb.toString();
    }

    /**
     * docs/COMMANDS.md 의 글. 단위 시험이 한국어로 그려 저장소의 파일과 글자 그대로 견준다 (CommandsDocTest, tools/dev/commands-doc.sh).
     * @param cs 운영과 같은 명령 표 ({@link CommandCatalog#fill})
     * @return 마크다운 글 (줄 끝 \n)
     */
    @NotShown("저장소의 문서: 단위 시험이 한국어로 만든다")
    public static String markdown(Commands cs) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 명령 목록\n\n");
        sb.append("> 이 파일은 손으로 고치지 않는다. 명령의 선언(`command/*`)을 고치고 `tools/dev/commands-doc.sh` 로 다시 만든다.\n");
        sb.append("> CI 의 단위 시험 `CommandsDocTest` 가 선언에서 그린 글과 이 파일을 견준다.\n\n");
        sb.append("폰 안 우분투의 터미널에서 `pocketop <명령> [인자…]` 로 부른다. 같은 목록을 `pocketop help` 가 영어로 보이고 (터미널 글은 언어 설정과 상관없이 영어다), `pocketop help <명령>` 이 인자를 설명한다.\n");
        sb.append("인자는 차례대로 주거나 `--이름 값`·`이름=값` 으로 준다. 마지막 인자는 남은 낱말을 다 받는다. 개발 컴퓨터의 adb 디버그 인텐트도 같은 명령을 받는다: ");
        sb.append("`adb shell am start -n io.github.gjaku1031.pocketop.avf/io.github.gjaku1031.pocketop.PocketopDebug --es pocketop \"<명령>\"` (답은 logcat 태그 `Pocketop`, [DEBUGGING](DEBUGGING.md)).\n\n");
        sb.append("다른 컴퓨터(서버)에서는 `pocketop remote open <Host>` 로 연 통로로 서버의 `~/.pocketop/pocketop` 이 같은 명령을 같은 등급으로 부른다 ([REMOTE](REMOTE.md)). ");
        sb.append("다만 서버에서는 허용 목록의 명령만 된다 (아래 표의 '서버' 칸이 '됨'). 나머지는 끝 코드 ").append(Exit.NOT_FROM_SERVER.code).append(" 로 거절한다.\n\n");
        sb.append("## 등급\n\n| 등급 | 누가 언제 |\n|---|---|\n");
        sb.append("| ").append(Grade.ALWAYS.label()).append(" | 게스트의 아무 프로그램. 개발자 옵션과 상관없다 |\n");
        sb.append("| ").append(Grade.DEVELOPER.label()).append(" | 폰의 설정 › 업데이트와 정보 › 개발자 옵션이 켜져 있을 때 |\n");
        sb.append("| ").append(Grade.PHONE.label()).append(" | 개발자 옵션 + 그때마다 폰 모달의 '허용'(지문·화면 잠금). 5분 안에 답이 없으면 거절 |\n");
        sb.append("| ").append(Grade.SCREEN.label()).append(" | 어떤 명령으로도 하지 못한다. 폰 화면에서 사람이 한다 (아래 표) |\n\n");
        sb.append("등급은 실수로 부르는 것을 막는 문턱이다. 우분투(게스트)는 가상 머신 안이라 앱의 파일과 메모리에 닿지 못하지만, 그 안의 프로그램은 모두 이 명령을 부를 수 있고 앱은 누가 불렀는지 가리지 못한다. ");
        sb.append("그래서 뜻을 품은 프로그램까지 막는 것은 폰에서 사람이 누르는 '허용'(지문·화면 잠금)과 폰 화면뿐이다. ");
        sb.append("adb 디버그 인텐트는 shell 만 가진 권한(DUMP)을 단 입구 `.PocketopDebug` 로만 받아, 폰의 다른 앱은 보내지 못한다.\n\n");
        sb.append("## 명령\n\n");
        sb.append("| 명령 | 등급 | 서버 | 오래·예약 | 하는 일 |\n|---|---|---|---|---|\n");
        for (Command c : listed(cs)) {
            String run = c.run() == Command.Run.TASK ? "오래" : c.run() == Command.Run.SCHEDULED ? "예약" : "";
            sb.append("| `").append(c.usage().replace("|", "\\|")).append("` | ").append(c.grade().label()).append(" | ").append(c.isFromServer() ? "됨" : "").append(" | ").append(run).append(" | ").append(c.title).append(c.isAdbOnly() ? " (adb 에서만)" : "").append(" |\n");
        }
        sb.append("\n- 서버: 원격 통로로 온 부름이다. 기본은 거절이고, '됨' 인 명령만 위의 등급 그대로 돈다. 되는 것은 폰의 기록·개인 정보를 돌려주지 않는 읽기, 알림, 통로 닫기, ");
        sb.append("그리고 일을 잃게 하지 않고 폰에 창을 띄우지 않으며 폰이 밖으로 붙지 않는 바꾸기다. 폰 허용이 필요한 명령(").append(Grade.PHONE.label()).append(")은 서버에서 늘 안 된다. ");
        sb.append("`settings set`·`settings reset` 은 열쇠에 따라 서버에서 거절한다 ([REMOTE](REMOTE.md)).\n");
        sb.append("- 화면이나 입력을 빼앗는 명령(데스크톱·스트리밍·터미널 열기, 잡기, 종료, 타일 누르기, 주소 열기)은 화면 밖 입구마다 ").append(ScreenTakeLimit.WINDOW_MS / 1000).append("초에 ").append(ScreenTakeLimit.MAX).append("번까지다. 넘으면 끝 코드 7.\n");
        sb.append("- 오래: 끝날 때까지 기다리며 진행을 한 줄씩 보인다. 명령줄을 끊어도 앱에서 일은 이어진다.\n");
        sb.append("- 예약: 부른 쪽(우분투·Pocketop)을 끝낼 수 있는 일이라 \"예약함\" 을 먼저 답하고 조금 뒤에 돈다. 결과는 다시 연결한 뒤 `pocketop status` 의 마지막 예약 일.\n\n");
        sb.append("## 명령 없음\n\n| 일 | 대신 |\n|---|---|\n");
        for (NotCommands.Item i : NotCommands.ALL) sb.append("| ").append(i.what()).append(" | ").append(i.where()).append(" |\n");
        List<String> locked = new ArrayList<>(io.github.gjaku1031.pocketop.settings.CommandLocked.POCKETOP);
        java.util.Collections.sort(locked);
        sb.append("\n이 일을 켜는 설정 열쇠(`").append(String.join("`, `", locked)).append("`)는 명령으로 바뀌지 않는다: `settings set`·`settings reset` 은 값과 상관없이 끝 코드 6으로 거절하고, ");
        sb.append("`settings reset-all`·설정 가져오기·백업 가져오기는 지금 값을 그대로 둔다. 폰 화면에서 사람이 한 가져오기·복원은 그대로 바꾼다.\n\n");
        List<String> ask = new ArrayList<>(io.github.gjaku1031.pocketop.settings.AskToTurnOn.POCKETOP);
        java.util.Collections.sort(ask);
        sb.append("켜려면 폰 허용이 필요한 설정 열쇠(`").append(String.join("`, `", ask)).append("`)는 명령으로 켜는 것만 개발자 옵션 + 폰 허용 등급이다. ");
        sb.append("명령으로 시작한 어떤 길도 꺼진 것을 켜지 않는다: 켜는 것은 그 열쇠의 켜기 명령뿐이다 (");
        List<String> how = new ArrayList<>();
        for (String k : ask) {
            String on = io.github.gjaku1031.pocketop.settings.AskToTurnOn.rule(k).onCommand();
            how.add("`" + k + "` → " + (on == null ? "`settings set " + k + " on`" : "`" + on.replace("pocketop ", "") + "`"));
        }
        sb.append(String.join(", ", how)).append("). ");
        sb.append("`settings set` 으로 다른 열쇠의 켜는 값을 쓰면 그 명령으로 안내하며 거절하고, `settings reset`·`settings reset-all`·설정 가져오기·백업 가져오기는 꺼진 열쇠를 지금 값 그대로 두고 답에 적는다. ");
        sb.append("끄기와 폰 화면에서 켜기는 그대로다.\n\n");
        sb.append("## 끝 코드\n\n| 코드 | 뜻 |\n|---|---|\n");
        for (Exit e : Exit.values()) sb.append("| ").append(e.code).append(" | ").append(e.label()).append(" |\n");
        sb.append("\n## 답의 꼴\n\n");
        sb.append("기본은 사람이 읽는 글이다: 답은 표준 출력, 진행·기다림·실패의 까닭은 표준 오류. `--json` 을 붙이면 표준 출력에 JSON 한 줄을 낸다:\n\n");
        sb.append("```json\n{\"ok\": true, \"exit\": 0, \"command\": \"settings get\", \"text\": \"…\"}\n```\n\n");
        sb.append("앱과는 게스트의 `/run/pocketop/pocketop.sock` 으로 줄 단위 JSON 을 주고받는다: 첫 줄 `pocketop 1 <토큰>`(토큰은 옆의 `pocketop.token`), ");
        sb.append("다음 줄 `{\"argv\": [\"settings\", \"get\", \"mouseSpeed\"]}`, 앱은 `{\"progress\": \"…\"}` 를 몇 줄 보낸 뒤 마지막에 위의 꼴 한 줄을 보낸다.\n");
        return sb.toString();
    }
}
