package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * 원격 통로(서버)로는 폰의 파일·기록을 열지 않는다 (docs/REMOTE.md, {@link Command#phoneOnly}).
 * 새 명령이 경로를 글 인자({@code str}/{@code optStr})로 받으면 여기서 걸린다: 경로는 {@link Command#path}/{@link Command#optPath} 로 선언한다.
 */
class PhoneOnlyTest {
    /** 경로나 밖의 주소를 받는 것처럼 보이는 인자 이름 (주소를 받으면 서버가 고른 곳으로 폰이 붙는다) */
    static final Pattern PATHLIKE = Pattern.compile("(?i).*(path|file|dir|folder|dest|out|font|theme|image|address|addr|host|url|server).*");

    @Test void 경로처럼_보이는_인자를_받는_명령은_폰에서만() {
        for (Command c : new TestCatalog().commands.all())
            for (Command.Param p : c.params()) {
                boolean looks = PATHLIKE.matcher(p.name).matches() || p.description.contains("경로") || p.description.contains("파일");   // 주소는 이름으로만 본다: 설명에 "주소" 가 있어도 목록에서 고르는 stream pc remove 는 밖에 붙지 않는다
                if (looks) assertTrue(c.isPhoneOnly(), c.cli() + " 의 인자 " + p.name + " 는 경로나 주소로 보인다: Command.path/optPath 로 선언하거나 .phoneOnly() 를 단다");
            }
    }

    @Test void 폰에서만_부르는_명령의_목록() {
        Set<String> got = new TreeSet<>();
        for (Command c : new TestCatalog().commands.all()) if (c.isPhoneOnly()) got.add(c.cli());
        // 바꾸면 docs/REMOTE.md 의 표와 함께 (서버에서 무엇이 안 되는지를 사람이 정한다)
        assertEquals(new TreeSet<>(Set.of("backup check", "backup export", "backup import", "camera on", "capture keyboard", "capture mouse", "desktop close",
                "favourite add", "favourite remove", "font import", "log export", "log read", "mic on", "notices clear", "notices list", "open", "quit",
                "remote open", "screen shot", "settings export", "settings import", "stream address", "stream pair", "terminal open", "theme import",
                "tile icon", "tile icon-reset", "tile press", "wallpaper clear", "wallpaper set")), got);
    }

    @Test void 통로에서만_거절하고_다른_입구는_그대로() {
        Gate gate = Gate.DEVELOPER_ON;
        Command c = Command.of("x_read", "읽기").grade(Grade.DEVELOPER).path("path", "읽을 파일");
        assertEquals(Exit.NOT_FROM_SERVER, gate.refuse(c, Entrance.REMOTE).exit);
        for (Entrance e : new Entrance[]{Entrance.GUEST, Entrance.ADB, Entrance.SCREEN}) assertEquals(null, gate.refuse(c, e), e.name());
    }
}
