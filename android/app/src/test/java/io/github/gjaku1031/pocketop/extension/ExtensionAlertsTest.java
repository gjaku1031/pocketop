package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.extension.ExtensionAlerts.Line;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 확장의 알림 줄이 넘칠 때 (ADR-0048 결정 6) */
class ExtensionAlertsTest {
    private static List<Line> lines(String ext, int n, long from) {
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new Line(ext, ext + "/" + i, from + i));
        return out;
    }

    @Test void 자리가_있으면_거두지_않는다() {
        assertEquals(List.of(), ExtensionAlerts.over(lines("a", ExtensionAlerts.LINES - 1, 0), "a/new"));
        assertEquals(List.of(), ExtensionAlerts.over(lines("a", ExtensionAlerts.LINES, 0), "a/5"), "덮는 줄은 자리가 늘지 않는다");
    }

    @Test void 많이_알린_확장의_오래된_줄부터_거둔다() {
        List<Line> up = new ArrayList<>(lines("quiet", 2, 0));
        up.addAll(lines("loud", ExtensionAlerts.LINES - 2, 100));
        assertEquals(List.of("loud/0"), ExtensionAlerts.over(up, "quiet/new"));
        assertEquals(List.of("loud/0"), ExtensionAlerts.over(up, "loud/new"));
    }
}
