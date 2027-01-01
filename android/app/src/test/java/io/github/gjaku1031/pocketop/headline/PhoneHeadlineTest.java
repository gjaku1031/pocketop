package io.github.gjaku1031.pocketop.headline;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline.Guest;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline.State;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.text.ShownText;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 폰 홈 머리줄 상태 글 고르기 (#303): 사람이 알아야 하는 상태만, 급한 것부터 */
class PhoneHeadlineTest {
    private static final String COMMAND_WAITING = "명령이 폰 답을 기다림", KEYBOARD_OFF = "키보드 잡기 꺼짐",
            WIFI_NAP = "Wi-Fi 연결 불안정 — 모바일 데이터 끄기 권장", VPN_LOSS = "VPN 때문에 영상 끊김 — VPN 앱에서 집 주소 제외·우회 허용", WIRELESS_OFF = "무선 디버깅 꺼짐 — 켜고 다시 꽂으면 120Hz";

    /** 잠깐 알림·알릴 것 없을 때 글이 없는 머리줄 module */
    private final PhoneHeadline head = new PhoneHeadline(() -> 0, (ms, r) -> { });

    private List<String> lines(State s) {
        String t = head.text(s);
        return t == null ? List.of() : List.of(t.split(java.util.regex.Pattern.quote(PhoneHeadline.SEP)));
    }

    private static State quiet() { return new State(false, Guest.OK, PacesetterStatus.APPLIED, false); }

    @Test void 알릴_것이_없으면_null() {
        assertNull(head.text(quiet()));
        assertNull(head.text(new State(false, Guest.OK, PacesetterStatus.OFF, false)),
                "모니터가 없으면(missesMonitor 아님) 기준 화면이 꺼져 있어도 조용");
    }

    @Test void 명령이_기다리면_맨_앞() {
        State s = new State(true, Guest.MISSING, PacesetterStatus.WIRELESS_OFF, true);
        List<String> ls = lines(s);
        assertEquals(COMMAND_WAITING, ls.get(0));
        assertEquals(3, ls.size());
        assertTrue(ls.get(1).startsWith("우분투 없음"));
        assertEquals(WIRELESS_OFF, ls.get(2), "기준 화면 줄 (무선 디버깅 꺼짐, #499)");
        assertEquals(List.of(COMMAND_WAITING, "우분투 갱신 필요 — 설정 > 우분투에서 갱신"),
                lines(new State(true, Guest.REFRESH, PacesetterStatus.APPLIED, false)), "갱신은 맨 뒤");
    }

    @Test void 우분투_없음_끊김_갱신() {
        assertEquals("우분투 설치 중단됨 · 6/7(우분투 설치) · 저장 공간 부족 — 공간을 비운 뒤 누르면 이어서 설치", head.text(State.fake("cut")));
        assertEquals("우분투 설치 중단됨 — 설정 > 우분투에서 이어서", head.text(new State(false, Guest.INTERRUPTED, PacesetterStatus.APPLIED, false)), "어디까지인지 모르는 판은 그대로");
        assertEquals("우분투 없음 — 설정 > 우분투에서 설치", head.text(new State(false, Guest.MISSING, PacesetterStatus.APPLIED, false)));
        assertTrue(head.text(new State(false, Guest.INTERRUPTED, PacesetterStatus.APPLIED, false)).contains("설정 > 우분투에서 이어서"));
        assertTrue(head.text(new State(false, Guest.REFRESH, PacesetterStatus.APPLIED, false)).contains("설정 > 우분투에서 갱신"));
    }

    @Test void 기준_화면은_할_일_한_마디와_함께() {
        String t = head.text(new State(false, Guest.OK, PacesetterStatus.NO_PORT, true));
        assertEquals("기준 화면이 모니터가 아님 — 무선 디버깅을 껐다 켜기", t);
        for (PacesetterStatus p : PacesetterStatus.values()) assertNotNull(PhoneHeadline.pacerTodo(p), p.name());
        assertTrue(PhoneHeadline.pacerTodo(PacesetterStatus.FAILED).startsWith("설정 > 모니터"));
        assertTrue(PhoneHeadline.pacerTodo(PacesetterStatus.OFF).startsWith("설정 > 모니터"), "켜고 끄는 줄과 다시 걸기가 있는 묶음 (#134)");
    }

    @Test void 무선_디버깅이_꺼진_채_모니터를_꽂으면_켜고_다시_꽂으라고() {
        // #499 사용자 12-09: 무선 디버깅 타일로 끈 채 꽂으면. 자동으로 켜지는 않는다
        assertEquals("무선 디버깅 꺼짐 — 켜고 다시 꽂으면 120Hz", head.text(new State(false, Guest.OK, PacesetterStatus.WIRELESS_OFF, true)));
        assertEquals(WIRELESS_OFF, PhoneHeadline.pacerLine(PacesetterStatus.WIRELESS_OFF, true), "페어링 풀림보다 꺼짐이 먼저");
    }

    @Test void 무선_디버깅이_꺼져도_모니터가_없으면_조용() {
        // #499: 은행 앱 때문에 일부러 꺼 둔 동안 경고를 띄우지 않는다
        assertFalse(PacesetterStatus.WIRELESS_OFF.missesMonitor(false));
        assertNull(head.text(new State(false, Guest.OK, PacesetterStatus.WIRELESS_OFF, false)));
    }

    @Test void 페어링이_풀렸으면_포트가_아니라_다시_페어링을_말한다() {
        // #456: Pocketop 키를 무선 디버깅이 더는 믿지 않는데 '와이파이·무선 디버깅을 봐 주세요'(NO_PORT)로 알렸다
        assertEquals("기준 화면 페어링 해제됨 — 설정 > 연결과 권한에서 다시 페어링",
                head.text(new State(false, Guest.OK, PacesetterStatus.NOT_PAIRED, true).pairingLost(true)));
        assertNull(head.text(new State(false, Guest.OK, PacesetterStatus.NOT_PAIRED, false).pairingLost(true)), "모니터가 없으면 조용");
    }

    @Test void 한_번도_페어링하지_않았으면_처음_페어링_안내() {
        // 메인 12-08: '풀렸어요' 는 페어링된 적이 있을 때만. 처음이면 main 의 NOT_PAIRED 글 그대로
        assertEquals("기준 화면이 모니터가 아님 — 설정 > 연결과 권한에서 페어링",
                head.text(new State(false, Guest.OK, PacesetterStatus.NOT_PAIRED, true)));
    }

    @Test void 키보드_잡기가_꺼졌을_때만_알린다() {
        // #391: 잡기가 꺼진 채면 키가 PC·터미널로 가지 않고 안드로이드로 샌다. 모니터에는 띄우지 않는다 (폰 머리줄만)
        assertNull(head.text(quiet()), "잡기가 켜져 있으면 조용");
        assertEquals(KEYBOARD_OFF, head.text(quiet().keyboardOff(true)));
        List<String> ls = lines(new State(true, Guest.MISSING, PacesetterStatus.APPLIED, false).keyboardOff(true));
        assertEquals(List.of(COMMAND_WAITING, KEYBOARD_OFF, "우분투 없음 — 설정 > 우분투에서 설치"), ls,
                "명령 대기 다음: 지금 친 키가 어디로 가는지가 우분투·기준 화면보다 급하다");
    }

    @Test void 와이파이_쉼은_키보드_잡기_다음() {
        // #305: 지금 보는 영상이 끊기는 까닭이라 우분투·기준 화면보다 앞. 글은 증상과 해 볼 일만 (사용자 12-13)
        assertEquals("Wi-Fi 연결 불안정 — 모바일 데이터 끄기 권장", head.text(quiet().wifiNap(true, true)));
        assertEquals("Wi-Fi 연결 불안정 — 공유기의 5GHz 채널 변경 권장", head.text(quiet().wifiNap(true, false)), "이미 꺼 둔 모바일 데이터를 끄라고 하지 않는다 (#65)");
        assertNull(head.text(quiet().wifiNap(false, true)));
        List<String> ls = lines(new State(true, Guest.MISSING, PacesetterStatus.APPLIED, false).wifiNap(true, true).keyboardOff(true));
        assertEquals(List.of(COMMAND_WAITING, KEYBOARD_OFF, WIFI_NAP, "우분투 없음 — 설정 > 우분투에서 설치"), ls,
                "키보드 잡기를 바꿔도 와이파이 쉼은 남는다");
    }

    @Test void VPN_탓_손실은_와이파이_쉼_다음() {
        // #64: 앱을 VPN 에서 통째로 빼라고 하지 않는다 (VPN 으로 ssh 하는 길이 끊긴다)
        assertEquals(List.of(KEYBOARD_OFF, WIFI_NAP, VPN_LOSS), lines(quiet().vpnLoss(true).wifiNap(true, true).keyboardOff(true)));
        assertNull(head.text(quiet().vpnLoss(false)));
    }

    @Test void 카메라_마이크_사용_중은_맨_앞() {
        // #420 (사용자 12-06): 명령 기다림보다 앞, 연 프로그램 이름과 막힌 까닭까지
        MediaInUse.Snapshot mic = new MediaInUse.Snapshot(false, true, null, "chrome", null, null);
        State s = new State(true, Guest.OK, PacesetterStatus.APPLIED, false).keyboardOff(true).media(mic);
        assertEquals(List.of("마이크 사용 중 · chrome", COMMAND_WAITING, KEYBOARD_OFF), lines(s));
        assertEquals(List.of("마이크 사용 중 · chrome", KEYBOARD_OFF), lines(quiet().media(mic).keyboardOff(true)),
                "다른 값을 나중에 바꿔도 사용 중은 남는다");
        assertNull(head.text(quiet().media(MediaInUse.Snapshot.NONE)), "둘 다 끄면 사라진다");
        assertEquals(List.of("마이크 사용 중 · chrome", "통화 중 — 마이크 꺼짐"),
                lines(quiet().media(new MediaInUse.Snapshot(false, true, null, "chrome", null, ShownText.of(R.string.block_mic_call)))));
    }

    @Test void 터미널_머신_연결은_머리줄에_없다() {
        // #332 단순화: 끊김·다시 붙기는 터미널 프로그램이 제 화면에 그린다
        assertNull(State.fake("machine"));
    }

    @Test void 새_업데이트는_머리줄에_넣지_않는다() {
        // 사용자 12-02: 머리줄은 명령 대기 > 우분투 없음 > 기준 화면 > 우분투 갱신 만
        for (String l : lines(State.fake("all"))) assertFalse(l.contains("업데이트"), l);
    }

    @Test void 디버그_가짜는_한_경우만_켠다() {
        assertEquals(List.of(COMMAND_WAITING), lines(State.fake("claude")));
        assertEquals(1, lines(State.fake("pacer")).size());
        assertEquals(1, lines(State.fake("ubuntu")).size());
        assertEquals(1, lines(State.fake("refresh")).size());
        assertEquals(List.of(KEYBOARD_OFF), lines(State.fake("keyboard")));
        assertNull(State.fake("update"));
        assertEquals(List.of(WIFI_NAP), lines(State.fake("wifi")));
        assertEquals(List.of("카메라·마이크 사용 중 · chrome"), lines(State.fake("media")));
        assertEquals(List.of("카메라 사용 중 · chrome"), lines(State.fake("camera")));
        assertEquals(List.of("마이크 사용 중 · chrome"), lines(State.fake("mic")));
        assertEquals(List.of("마이크 사용 중 · chrome", "통화 중 — 마이크 꺼짐"), lines(State.fake("blocked")));
        assertEquals(List.of(VPN_LOSS), lines(State.fake("vpn")));
        assertEquals(8, lines(State.fake("all")).size());
        assertNull(State.fake("모름"));
    }

    @Test void 화면은_카메라_마이크를_아이콘으로_그린다() {
        String cam = MediaInUse.glyph(MediaInUse.Kind.CAMERA, false), mic = MediaInUse.glyph(MediaInUse.Kind.MIC, false);
        String micOff = MediaInUse.glyph(MediaInUse.Kind.MIC, true), camOff = MediaInUse.glyph(MediaInUse.Kind.CAMERA, true);
        assertEquals(List.of(new PhoneHeadline.Part(cam + mic, MediaInUse.Tone.LIVE, PhoneHeadline.Shade.ORANGE), new PhoneHeadline.Part(" chrome", null, PhoneHeadline.Shade.ORANGE)),
                head.parts(State.fake("media")), "켜짐: 아이콘 + 연 프로그램, '사용 중' 글은 없다");
        assertEquals(List.of(new PhoneHeadline.Part(mic, MediaInUse.Tone.LIVE, PhoneHeadline.Shade.ORANGE), new PhoneHeadline.Part(" chrome", null, PhoneHeadline.Shade.ORANGE),
                        new PhoneHeadline.Part(PhoneHeadline.SEP, null, PhoneHeadline.Shade.GRAY),
                        new PhoneHeadline.Part(mic, MediaInUse.Tone.BLOCKED, PhoneHeadline.Shade.ORANGE), new PhoneHeadline.Part(" 통화 중 — 마이크 꺼짐", null, PhoneHeadline.Shade.ORANGE)),
                head.parts(State.fake("blocked")), "막힘: 노란 아이콘 + 까닭");
        MediaInUse.Snapshot muted = new MediaInUse.Snapshot(false, false, true, true, "zoom", "chrome", null, null, null, null);
        assertEquals(List.of(new PhoneHeadline.Part(camOff + micOff, MediaInUse.Tone.OFF, PhoneHeadline.Shade.ORANGE), new PhoneHeadline.Part(" zoom, chrome", null, PhoneHeadline.Shade.ORANGE),
                        new PhoneHeadline.Part(PhoneHeadline.SEP, null, PhoneHeadline.Shade.GRAY), new PhoneHeadline.Part(KEYBOARD_OFF, null, PhoneHeadline.Shade.ORANGE)),
                head.parts(quiet().media(muted).keyboardOff(true)), "골라서 끔: 빗금 아이콘, 다른 알림은 글 그대로");
        assertEquals(List.of(), head.parts(quiet()), "알릴 것이 없으면 빈 목록");
    }

    @Test void 우분투가_없거나_끊겼으면_터미널_데스크탑을_못_띄운다() {
        assertTrue(Guest.MISSING.unusable());
        assertTrue(Guest.INTERRUPTED.unusable());
        assertFalse(Guest.REFRESH.unusable());
        assertFalse(Guest.OK.unusable());
        assertEquals(Guest.MISSING, Guest.of(io.github.gjaku1031.pocketop.guest.GuestState.read(), false, false), "시험에서는 설치 안 된 것으로 읽힌다");
        assertEquals(Guest.INSTALLING, Guest.of(io.github.gjaku1031.pocketop.guest.GuestState.read(), true, false));
        assertTrue(Guest.INSTALLING.unusable());
        assertEquals(Guest.IMPOSSIBLE, Guest.of(io.github.gjaku1031.pocketop.guest.GuestState.read(), false, true));
        assertTrue(Guest.IMPOSSIBLE.unusable());
        assertEquals(List.of(), head.parts(new State(false, Guest.IMPOSSIBLE, PacesetterStatus.APPLIED, false)), "켤 수 없는 폰에 깔라고 하지 않는다");
        assertEquals(List.of(), head.parts(new State(false, Guest.INSTALLING, PacesetterStatus.APPLIED, false)), "까는 중에는 끊겼다고 하지 않는다");
    }

    @Test void 켜졌는지_모르면_확인하라고_한다() {
        assertEquals("기준 화면이 모니터가 아님 — 무선 디버깅이 켜져 있는지 확인", PhoneHeadline.pacerLine(PacesetterStatus.WIRELESS_UNKNOWN, false));
    }
}
