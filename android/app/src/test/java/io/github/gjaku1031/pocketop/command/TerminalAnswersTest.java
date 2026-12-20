package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 터미널 글은 영어만 (기획서 결정 128): 폰의 언어가 한국어여도 화면 밖 입구로 부른 모든 명령의 답·진행·실패 글에 한글이 없다.
 * 운영과 같은 명령 표에 가짜 기능을 붙여, 인자는 영어 낱말로 채워 명령마다 부른다. 사람이 넣은 글은 이 시험에서 영어 낱말뿐이다.
 * 예외는 하나: 언어 설정의 값 이름 {@code ko(한국어)} 는 어느 언어에서나 제 이름으로 보인다.
 * 명령이 메인 스레드나 다른 스레드에서 글을 만들거나 굳은 글을 쥐면 여기서 걸린다 (가짜 기능 너머의 운영 포트는 Texts.carry 로 언어를 싣는다).
 */
class TerminalAnswersTest {
    private static final Pattern HANGUL = Pattern.compile("[ㄱ-ㅎㅏ-ㅣ가-힣]");

    /** @return 글에 한글이 있는가 (언어의 제 이름은 빼고) */
    private static boolean hangul(String text) { return HANGUL.matcher(text.replace("ko(한국어)", "ko")).find(); }

    /** @return 인자 하나의 값 (고를 값이 있으면 첫째, 아니면 형에 맞는 영어 낱말) */
    private static String value(Command.Param p) {
        if (p.choices != null && p.choices.length > 0) return p.choices[0];
        return switch (p.type) {
            case "boolean" -> "on";
            case "integer", "number" -> "1";
            default -> "x";
        };
    }

    /** @return 명령줄 낱말: 명령의 낱말 + 반드시 줄 인자 */
    private static List<String> argv(Command c) {
        List<String> a = new ArrayList<>(List.of(c.cli().split(" ")));
        for (Command.Param p : c.params()) {
            if (!p.required) continue;
            if (p.named) a.add("--" + p.name);
            a.add(value(p));
        }
        return a;
    }

    @Test void 모든_명령의_답이_영어다() {
        CommandStatus.setLastJob(null);   // 앞 시험이 남긴 것 (정적)
        for (Entrance from : new Entrance[]{Entrance.GUEST, Entrance.ADB, Entrance.REMOTE}) {
            for (boolean allow : new boolean[]{true, false}) {
                TestCatalog t = new TestCatalog();
                t.developer = true;
                t.phone.allow = allow;
                List<String> checked = new ArrayList<>();
                for (Command c : t.commands.all()) {
                    List<String> argv = argv(c);
                    List<String> progress = new ArrayList<>();
                    Exchange.Result r = t.exchange(from).run(argv, progress::add);
                    String what = from + " " + String.join(" ", argv) + " (허용 " + allow + ")";
                    assertFalse(hangul(r.reply().text), what + " → " + r.reply().text);
                    for (String p : progress) assertFalse(hangul(p), what + " 진행 → " + p);
                    checked.add(c.cli());
                }
                assertTrue(checked.size() > 60, "명령 표 전체를 돈다: " + checked.size());
                // 예약한 일과 기다리는 일의 남긴 글도 터미널에서 읽으면 영어 (pocketop status)
                String last = Texts.inTerminal(CommandStatus::lastJob);
                if (last != null) assertFalse(hangul(last), from + " 예약한 일 → " + last);
            }
        }
        // 도움말·끝 코드 글·없는 명령
        TestCatalog t = new TestCatalog();
        for (String[] argv : new String[][]{{"help"}, {"help", "settings"}, {"nope"}, {"settings"}, {"settings", "set"}}) {
            String text = t.run(Entrance.GUEST, argv).reply().text;
            assertFalse(hangul(text), String.join(" ", argv) + " → " + text);
        }
    }
}
