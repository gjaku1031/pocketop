package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.screen.phone.PhoneHeadline.Guest;
import io.github.gjaku1031.pocketop.screen.phone.PhoneHeadline.Part;
import io.github.gjaku1031.pocketop.screen.phone.PhoneHeadline.Shade;
import io.github.gjaku1031.pocketop.screen.phone.PhoneHeadline.State;
import io.github.gjaku1031.pocketop.screen.phone.PhoneHeadline.Toast;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.screen.phone.PhoneHeadline;
import io.github.gjaku1031.pocketop.text.ShownText;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 머리줄 module 의 잠깐 알림 (#461): 수명·교체·우선, 상태·알릴 것 없을 때 글과 한 목록 */
class HeadlineToastTest {
    private long now = 1_000;
    private final List<Long> scheduled = new ArrayList<>();
    private final PhoneHeadline head = new PhoneHeadline(() -> now, (ms, r) -> scheduled.add(ms));

    private static State quiet() { return new State(false, Guest.OK, PacesetterStatus.APPLIED, false); }

    @Test void 결과_알림은_5초_뒤_사라지고_빈_줄로() {
        assertNull(head.text(quiet()), "알릴 것이 없으면 빈 줄 (#464: 글자 크기·모니터 글 없음)");
        assertTrue(head.parts(quiet()).isEmpty());
        head.toast(Toast.INFO, "Chrome 에 엶: example.com");
        assertEquals("Chrome 에 엶: example.com", head.text(quiet()));
        assertEquals(List.of(5_000L), scheduled, "사라질 때 다시 그리게 예약");
        now += 4_999;
        assertEquals("Chrome 에 엶: example.com", head.text(quiet()));
        now += 1;
        assertNull(head.text(quiet()));
        assertTrue(head.parts(quiet()).isEmpty());
    }

    @Test void 새_알림이_오면_그것으로_같은_글이면_5초를_다시_센다() {
        head.toast(Toast.INFO, "가");
        now += 2_000;
        head.toast(Toast.INFO, "나");
        assertEquals("나", head.text(quiet()));
        now += 4_000;
        head.toast(Toast.INFO, "나");
        now += 4_000;
        assertEquals("나", head.text(quiet()), "같은 글이 또 오면 그때부터 5초");
        now += 1_000;
        assertNull(head.text(quiet()));
    }

    @Test void 주황은_회색에_밀리지_않는다() {
        head.toast(Toast.WARN, "⚠ 확장 — 응답 필요");
        now += 1_000;
        head.toast(Toast.INFO, "Chrome 에 엶: example.com");
        assertEquals("⚠ 확장 — 응답 필요", head.text(quiet()));
        assertEquals(Shade.ORANGE, head.parts(quiet()).get(0).shade);
        now += 4_000;
        assertEquals("Chrome 에 엶: example.com", head.text(quiet()), "주황이 끝나면 기다리던 회색이 남은 시간만큼");
        now += 1_000;
        assertNull(head.text(quiet()), "회색은 온 때부터 5초");
        head.toast(Toast.WARN, "가");
        head.toast(Toast.WARN, "나");
        assertEquals("나", head.text(quiet()), "주황끼리는 새 것으로");
    }

    @Test void 진행_글은_낸_쪽이_끝낼_때까지_회색() {
        head.progress("backup", "백업: 준비 중…");
        now += 60_000;
        assertEquals("백업: 준비 중…", head.text(quiet()));
        assertEquals(Shade.GRAY, head.parts(quiet()).get(0).shade);
        head.progress("backup", "백업: 3/10");
        now += 60_000;
        assertEquals("백업: 3/10", head.text(quiet()), "같은 열쇠는 글만 바꾼다");
        head.progressEnd("backup");
        assertNull(head.text(quiet()));
    }

    @Test void 진행_중_온_알림은_앞에_보였다가_끝나면_진행_글이_다시() {
        head.progress("backup", "백업: 3/10");
        head.toast(Toast.INFO, "Chrome 에 엶: example.com");
        assertEquals("Chrome 에 엶: example.com", head.text(quiet()));
        now += 5_000;
        assertEquals("백업: 3/10", head.text(quiet()), "안내가 끝나면 진행 글");
        head.toast(Toast.WARN, "⚠ 확장");
        assertEquals("⚠ 확장", head.text(quiet()));
        assertEquals(Shade.ORANGE, head.parts(quiet()).get(0).shade);
        now += 5_000;
        assertEquals("백업: 3/10", head.text(quiet()), "주황이 와도 진행 글은 지워지지 않는다");
    }

    @Test void 결과는_진행_글을_끝내고_5초() {
        // 백업: 끝나면 진행 글을 끝내고 결과(저장·실패)를 잠깐 알림으로
        head.progress("backup", "백업: 9/10");
        head.progressEnd("backup");
        head.toast(Toast.WARN, "백업: 백업을 내보낼 수 없습니다");
        now += 5_000;
        assertNull(head.text(quiet()), "실패 뒤에 옛 진행 글이 돌아오지 않는다");
    }

    @Test void 진행_글은_열쇠마다_나중_것이_보인다() {
        head.progress("backup", "백업: 3/10");
        head.progress("debug", "시험 진행");
        assertEquals("시험 진행", head.text(quiet()));
        head.progressEnd("debug");
        assertEquals("백업: 3/10", head.text(quiet()), "하나가 끝나도 다른 진행 글은 남는다");
        head.progressEnd("없는 열쇠");
        assertEquals("백업: 3/10", head.text(quiet()));
    }

    @Test void 알림은_주황_알릴_것보다_위() {
        State s = quiet().keyboardOff(true);
        head.toast(Toast.INFO, "Chrome 에 엶: example.com");
        List<Part> ps = head.parts(s);
        assertEquals("Chrome 에 엶: example.com", ps.get(0).text);
        assertEquals(Shade.GRAY, ps.get(0).shade);
        assertEquals("키보드 잡기 꺼짐", ps.get(2).text);
        assertEquals(Shade.ORANGE, ps.get(2).shade, "알릴 것은 주황 그대로");
        now += 5_000;
        assertEquals("키보드 잡기 꺼짐", head.text(s));
    }

    @Test void 카메라_마이크_아이콘은_알림_뒤에_남는다() {
        // #420: 사용 중 아이콘은 머리줄에서 사라지지 않는다. 넘치는 뒤쪽은 화면이 자른다
        State s = quiet().media(new MediaInUse.Snapshot(false, true, null, "chrome", null, null)).keyboardOff(true);
        head.toast(Toast.WARN, "⚠ 확장");
        List<Part> ps = head.parts(s);
        assertEquals("⚠ 확장", ps.get(0).text);
        assertEquals(new Part(PhoneHeadline.SEP, null, Shade.GRAY), ps.get(1));
        assertEquals(MediaInUse.Tone.LIVE, ps.get(2).tone, "아이콘이 알림 바로 뒤");
        assertEquals(" chrome", ps.get(3).text);
        assertEquals("⚠ 확장  ·  마이크 사용 중 · chrome  ·  키보드 잡기 꺼짐", head.text(s));
    }

    @Test void 관문_글은_같은_목록의_카메라_마이크만() {
        State s = quiet().media(new MediaInUse.Snapshot(true, true, false, false, "chrome", "chrome", null, ShownText.of(R.string.block_mic_call), null, null));
        head.toast(Toast.WARN, "⚠ 확장");
        assertEquals("카메라·마이크 사용 중 · chrome / 통화 중 — 마이크 꺼짐", head.media(s));
        assertEquals("없음", head.media(quiet()));
        assertTrue(head.text(s).startsWith("⚠ 확장  ·  카메라·마이크 사용 중 · chrome"));
    }

    @Test void 바뀌면_알린다() {
        int[] n = {0};
        Runnable r = () -> n[0]++;
        head.addObserver(r);
        head.toast(Toast.INFO, "가");
        assertEquals(1, n[0]);
        head.removeObserver(r);
        head.toast(Toast.INFO, "나");
        assertEquals(1, n[0]);
    }

    @Test void 진행_글이_바뀌거나_끝나면_알린다() {
        int[] n = {0};
        head.addObserver(() -> n[0]++);
        head.progress("backup", "가");
        head.progress("backup", "가");
        head.progressEnd("backup");
        head.progressEnd("backup");
        assertEquals(2, n[0], "같은 글·없는 열쇠의 끝은 다시 알리지 않는다");
    }

    @Test void 모니터_구석에_보일_잠깐_알림은_살아_있는_것만이고_진행_글은_아니다() {
        assertNull(head.brief());
        head.progress("backup", "백업 중");
        assertNull(head.brief(), "진행 글은 끝날 때까지 남는 글이라 잠깐 알림이 아니다 (#19)");
        head.toast(Toast.INFO, "백업을 내보냈어요");
        assertEquals(new PhoneHeadline.Brief("백업을 내보냈어요", false), head.brief());
        head.toast(Toast.WARN, "Chrome 을 열지 못했어요");
        assertEquals(new PhoneHeadline.Brief("Chrome 을 열지 못했어요", true), head.brief(), "경고가 앞");
        now += PhoneHeadline.TOAST_MS;
        assertNull(head.brief(), "수명이 끝나면 걷는다");
    }

    @Test void 종류는_디버그_이름으로도() {
        assertNull(Toast.of("progress"), "진행 글은 열쇠가 있는 다른 길");
        assertEquals(Toast.INFO, Toast.of("info"));
        assertEquals(Toast.WARN, Toast.of("warn"));
        assertEquals(Toast.WARN, Toast.of("경고"));
        assertNull(Toast.of("모름"));
    }
}
