package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 알림 타일과 지난 알림 페이지 (#16) */
class NoticeBoardTest {
    private static TileGrid.Tile tile(NoticeBoard n) {
        List<TileGrid.Tile> home = PhoneScreenTiles.tiles(new PhoneScreenState.Builder().notices(n).build()).home();
        return home.stream().filter(t -> t.id.equals("notices")).findFirst().orElseThrow();
    }

    @Test void 기다리는_요청이_있으면_강조하고_수를_보인다() {
        TileGrid.Tile t = tile(new NoticeBoard(2, 1, List.of()));
        assertEquals("notices", t.id);
        assertTrue(t.alert);
        assertEquals("3", t.badge, "기다리는 요청 2 + 안 읽은 것 1");
        assertEquals("기다리는 요청 2개", t.sub);
        assertEquals(PhoneScreenTiles.Action.Kind.NOTICES, new PhoneScreenTiles().press(t).kind());
    }

    @Test void 안_읽은_것만_있으면_강조하지_않는다() {
        TileGrid.Tile t = tile(new NoticeBoard(0, 3, List.of()));
        assertFalse(t.alert);
        assertEquals("3", t.badge);
        assertNull(tile(NoticeBoard.NONE).badge);
        assertEquals("99+", tile(new NoticeBoard(0, 120, List.of())).badge);
        assertEquals("안 읽음 3", t.sub);
        assertEquals("새 알림 없음", tile(NoticeBoard.NONE).sub);
    }

    @Test void 비우면_타일의_배지는_기다리는_수다() throws InterruptedException {
        Notices n = io.github.gjaku1031.pocketop.notice.TestNotices.make();
        n.post(io.github.gjaku1031.pocketop.notice.PocketopRequest.approve("허용할 일", ""), a -> { });
        n.ask(io.github.gjaku1031.pocketop.notice.PocketopRequest.approve("답이 없던 일", ""), 0);   // 시간이 넘은 것은 안 읽은 알림이다
        assertEquals("2", tile(NoticeBoard.of(n)).badge);
        n.removePast(NoticeBoard.of(n).rows().get(0).past());
        assertEquals("1", tile(NoticeBoard.of(n)).badge);
        n.ask(io.github.gjaku1031.pocketop.notice.PocketopRequest.approve("답이 없던 일", ""), 0);   // 시간이 넘은 것은 안 읽은 알림이다
        n.clearPast();
        TileGrid.Tile t = tile(NoticeBoard.of(n));
        assertEquals("1", t.badge);
        assertTrue(t.alert);
        assertEquals("기다리는 요청 1개", t.sub);
        assertTrue(NoticeBoard.of(n).rows().isEmpty());
    }

    @Test void 지난_알림_줄은_기기_언어로() {
        NoticeBoard n = new NoticeBoard(0, 0, List.of(new Notices.Past(0, "t", Outcome.NO_LOCK)));
        assertTrue(n.rows().get(0).sub().startsWith("화면 잠금이 없어 거절됨 · "), n.rows().toString());
        TestTexts.use("en");
        assertTrue(n.rows().get(0).sub().startsWith("Denied: no screen lock · "), n.rows().toString());
    }
}
