package io.github.gjaku1031.pocketop.favourite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** 즐겨찾기 타일을 누른 뒤의 상태 (#157) */
class FavouriteRunsTest {
    private static final Favourite APP = new Favourite(1, Favourite.Kind.APP, "파일", "org.kde.dolphin", "", "");
    private static final Favourite COMMAND = new Favourite(2, Favourite.Kind.COMMAND, "백업", "backup", "", "");

    private final List<String> did = new ArrayList<>();
    private final List<Consumer<String>> ended = new ArrayList<>();
    private int changes;
    private final FavouriteRuns runs = new FavouriteRuns(new FavouriteRuns.Port() {
        @Override public void open(String app, boolean front, Consumer<String> e) { did.add("열기 " + app + (front ? " 앞으로" : "")); ended.add(e); }
        @Override public Runnable command(String command, Consumer<String> e) { did.add("명령 " + command); ended.add(e); return () -> did.add("멈춤"); }
        @Override public void tell(String text) { did.add("알림 " + text); }
    });

    FavouriteRunsTest() { runs.addObserver(() -> changes++); }

    @Test void 도는_동안은_켜져_있고_됐으면_조용히_꺼진다() {
        runs.command(COMMAND);
        assertEquals(Set.of("fav:2"), runs.state().running());
        runs.command(COMMAND);
        assertEquals(List.of("명령 backup"), did, "도는 동안 다시 눌러도 또 돌지 않는다");
        ended.get(0).accept(null);
        assertEquals(FavouriteRuns.State.NONE, runs.state());
        assertEquals(2, changes);
        assertEquals(1, did.size());
    }

    @Test void 안_되면_까닭이_타일과_머리줄에_보이고_다시_누르면_지워진다() {
        runs.open(APP, true);
        ended.get(0).accept("없는 앱");
        assertEquals(Map.of("fav:1", "없는 앱"), runs.state().failed());
        assertEquals(List.of("열기 org.kde.dolphin 앞으로", "알림 " + Texts.get(R.string.favourite_failed, "파일", "없는 앱")), did);
        runs.open(APP, false);
        assertEquals(Map.of(), runs.state().failed());
        ended.get(1).accept(null);
        assertEquals(FavouriteRuns.State.NONE, runs.state());
    }

    @Test void 멈춘_명령의_끝은_실패가_아니고_그_뒤에_다시_누른_것을_끝내지_않는다() {
        runs.command(COMMAND);
        runs.stop(COMMAND.id());
        assertEquals(FavouriteRuns.State.NONE, runs.state());
        runs.command(COMMAND);
        ended.get(0).accept("죽음");
        assertEquals(Set.of("fav:2"), runs.state().running());
        assertEquals(List.of("명령 backup", "멈춤", "명령 backup"), did);
    }

    @Test void 지운_타일의_끝은_알리지_않는다() {
        runs.command(COMMAND);
        runs.forget(COMMAND.id());
        ended.get(0).accept("안 됨");
        assertEquals(FavouriteRuns.State.NONE, runs.state());
        assertEquals(List.of("명령 backup"), did, "하던 일을 멈추지도 않는다");
    }

    @Test void 우분투_밖의_실패도_남고_되면_거둔다() {
        runs.failed(APP, "모니터 없음");
        assertTrue(runs.state().failed().containsKey("fav:1"));
        runs.worked(APP);
        assertEquals(FavouriteRuns.State.NONE, runs.state());
    }

    @Test void 끝_코드와_마지막_줄로_까닭을_고른다() {
        for (int ok : new int[]{0, 129, 130, 137, 141, 143}) assertNull(FavouriteRuns.why(ok, "글"), String.valueOf(ok));
        assertEquals(Texts.get(R.string.favourite_command_missing), FavouriteRuns.why(127, "bash: line 1: nope: command not found"));
        assertEquals(Texts.get(R.string.favourite_command_denied), FavouriteRuns.why(126, "x"));
        assertEquals(Texts.get(R.string.favourite_command_code, 3), FavouriteRuns.why(3, " \n\n"));
        assertEquals("cp: 공간이 없음", FavouriteRuns.why(1, "시작\n\u001b[31mcp:\t공간이 없음\u001b[0m\r\n \n"));
        assertEquals(120, FavouriteRuns.why(1, "가".repeat(500)).length());
        assertEquals("제목 뒤", FavouriteRuns.why(1, "\u001b]0;창 제목\u0007제목 뒤"));
    }
}
