package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;

/** 화면에서 테마를 고른 뒤의 차례: 물을 것이 있을 때만 묻고, 하는 동안을 알린다 */
class ThemeWorkTest {
    @TempDir Path dir;
    private FakeExtensionPort port;
    private ThemeWork work;
    /** 아직 돌지 않은 일: 시험이 차례로 돌린다 */
    private final Deque<Runnable> later = new ArrayDeque<>();
    private final List<String> told = new ArrayList<>(), states = new ArrayList<>();
    private final List<List<String>> asked = new ArrayList<>();

    @BeforeEach void make() {
        port = new FakeExtensionPort(dir.toFile());
        Map<String, Object> m = FakeExtensionPort.manifest("look", "1.0.0");
        m.put("themes", Examples.array(Examples.object("id", "a", "name", Examples.object("en", "A"), "pocketop", Examples.object("font", "mono")),
                Examples.object("id", "b", "name", Examples.object("en", "B"), "pocketop", Examples.object("colors", Examples.object("background", "#102030")))));
        port.installed(m, "file");
        work = new ThemeWork(new Extensions(port, TestNotices.make()), later::add, later::add, r -> told.add(r.title()));
        work.addObserver(() -> states.add(work.doing()));
    }

    private void pick(String theme) { work.pick(theme, asked::add); }
    private void run() { while (!later.isEmpty()) later.poll().run(); }

    @Test void 바뀐_것이_없으면_묻지_않고_한다() {
        pick("look/a");
        assertEquals("look/a", work.doing());
        pick("look/b");   // 하는 동안 또 누른 것은 흘린다
        run();
        assertEquals("mono", port.pocketop.get(PocketopSettings.PHONE_FONT));
        pick(ThemeWork.NONE);
        run();
        assertTrue(port.pocketop.saved.isEmpty(), port.pocketop.saved.toString());
        assertEquals(List.of("테마를 입혔어요", "테마를 해제했어요"), told);
        assertEquals(Arrays.asList("look/a", null, "", null), states);
        assertEquals(List.of(), asked);
    }

    @Test void 바뀐_것이_있으면_묻고_답대로_한다() {
        pick("look/a");
        run();
        port.pocketop.saved.put(PocketopSettings.PHONE_FONT, "system");
        pick(ThemeWork.NONE);
        run();
        assertEquals(List.of(List.of("폰 화면의 글꼴")), asked);
        assertNull(work.doing(), "묻는 동안 다른 것을 눌러도 된다: 답하지 않으면 아무 일도 없다");
        assertEquals("system", port.pocketop.get(PocketopSettings.PHONE_FONT));
        work.go("look/b", true);
        run();
        assertEquals("system", port.pocketop.get(PocketopSettings.PHONE_FONT), "지금 그대로 두기");
        assertEquals("#102030", port.pocketop.get(PocketopSettings.PHONE_COLOR));
        work.go(ThemeWork.NONE, false);
        run();
        assertEquals(Map.of(PocketopSettings.PHONE_FONT, "system"), port.pocketop.saved);
    }

    @Test void 할_수_없으면_까닭을_알리고_다시_누를_수_있다() {
        port.other = "백업";
        pick("look/a");
        run();
        pick(ThemeWork.NONE);
        run();
        assertEquals(List.of("테마를 입히지 못했어요: 백업 중이에요. 끝난 뒤에 다시 해 주세요", "테마를 해제하지 못했어요: 백업 중이에요. 끝난 뒤에 다시 해 주세요"), told);
        assertNull(work.doing());
    }
}
