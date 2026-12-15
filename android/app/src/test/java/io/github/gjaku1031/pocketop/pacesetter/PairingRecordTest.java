package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 기준 화면 페어링 기록 (#481): #456 규칙 다섯과 '알릴지'. 저장소는 가짜 */
class PairingRecordTest {
    /** 메모리 저장소. pairedOnce 가 null 이면 기록이 없는 것 (#456 전 설치) */
    static final class FakeStore implements PairingRecord.Store {
        boolean paired;
        Boolean pairedOnce;
        FakeStore(boolean paired, Boolean pairedOnce) { this.paired = paired; this.pairedOnce = pairedOnce; }
        @Override public boolean paired() { return paired; }
        @Override public Boolean pairedOnce() { return pairedOnce; }
        @Override public void write(boolean paired, boolean pairedOnce) { this.paired = paired; this.pairedOnce = pairedOnce; }
    }

    /** 이 폰에서 페어링한 적이 있고 지금도 페어링돼 있다 */
    private static PairingRecord pairedRecord() { return new PairingRecord(new FakeStore(true, true)); }

    @Test
    void 처음_설치는_페어링이_없어도_풀렸다고_알리지_않는다() {
        PairingRecord r = new PairingRecord(new FakeStore(false, null));
        assertFalse(r.notPairedBlocked(true), "모니터를 꽂아도 머리줄의 처음 안내만 (메인 12-08)");
        assertFalse(r.keyRejected(), "걸기가 키 거절을 봐도");
        assertFalse(r.lost());
    }

    @Test
    void 페어링된_적이_있으면_풀렸을_때_알린다() {
        PairingRecord r = pairedRecord();
        assertTrue(r.keyRejected(), "걸기·풀기가 키 거절(NOT_PAIRED)을 봄");
        assertFalse(r.paired(), "'페어링함' 을 지운다: 다음부터 붙어 보지 않는다");
        assertTrue(r.lost());
    }

    @Test
    void 모니터_연결_한_번에_알림은_한_번이고_뽑으면_다시() {
        PairingRecord r = new PairingRecord(new FakeStore(false, true));   // 풀린 채로 Pocketop 이 떴다
        assertTrue(r.notPairedBlocked(true), "모니터를 꽂음 → 알림");
        assertFalse(r.notPairedBlocked(true), "같은 연결의 다시 걸기·무선 디버깅 켜짐 → 또 띄우지 않음");
        r.monitorRemoved();
        assertTrue(r.notPairedBlocked(true), "뽑고 다시 꽂음 → 다시 (알림을 지운 뒤에도 페어링할 길이 보이게)");
        assertFalse(r.notPairedBlocked(false), "모니터가 없으면 걸 일이 없어 알리지 않는다");
    }

    @Test
    void 방금_풀렸으면_이번_연결에서_띄웠어도_다시_알린다() {
        PairingRecord r = pairedRecord();
        assertTrue(r.keyRejected());
        assertFalse(r.notPairedBlocked(true), "곧이은 걸기는 이미 알렸다");
        r.pairingEnded(true);   // 다시 페어링했다가
        assertTrue(r.keyRejected(), "같은 연결에서 또 풀림 → 새 일이라 다시");
    }

    @Test
    void 폰_셸의_거절만으로는_지우지도_알리지도_않고_직접_붙어_보게_한다() {
        PairingRecord r = pairedRecord();
        assertTrue(r.shellRejected(), "기준 화면 일꾼이 직접 붙어 본다");
        assertTrue(r.paired(), "'페어링함' 은 그대로 (폰 셸이 페어링 전에 붙기 시작해 페어링 뒤에 거절을 알릴 수 있다)");
        assertFalse(r.lost());
        assertFalse(new PairingRecord(new FakeStore(false, true)).shellRejected(), "이미 풀렸으면 볼 것이 없다");
    }

    @Test
    void 페어링하는_동안에는_알리지_않고_셸_거절도_보지_않는다() {
        PairingRecord r = pairedRecord();
        r.pairingStarted();
        assertTrue(r.pairing());
        assertFalse(r.shellRejected(), "방금 한 페어링을 지우게 된다");
        assertFalse(r.keyRejected(), "페어링 알림(코드 입력)이 떠 있다");
        assertFalse(r.paired(), "그래도 거절은 기록한다");
        assertFalse(r.notPairedBlocked(true));
        r.pairingEnded(false);
        assertFalse(r.pairing());
        assertFalse(r.paired(), "실패한 페어링은 '페어링함' 을 바꾸지 않는다");
        assertTrue(r.notPairedBlocked(true), "페어링을 그만두면 다시 알린다");
    }

    @Test
    void 기록이_없는_옛_설치는_지금_페어링으로_페어링된_적을_대신하고_풀릴_때_적어_둔다() {
        FakeStore s = new FakeStore(true, null);   // #456 전에 페어링한 폰
        PairingRecord r = new PairingRecord(s);
        assertTrue(r.pairedOnce(), "업그레이드: 지금 페어링돼 있으면 된 적이 있다");
        assertTrue(r.keyRejected(), "풀리면 알린다");
        assertEquals(Boolean.TRUE, s.pairedOnce, "풀린 뒤에도 남게 기록");
        assertTrue(new PairingRecord(s).lost(), "Pocketop 이 다시 떠도 '풀렸어요'");
        assertFalse(new PairingRecord(new FakeStore(false, null)).pairedOnce(), "처음 설치");
    }

    @Test
    void 페어링된_적은_한_번_true_면_내려가지_않는다() {
        FakeStore s = new FakeStore(false, false);
        PairingRecord r = new PairingRecord(s);
        assertFalse(r.pairedOnce());
        r.keyAccepted();   // 걸기가 APPLIED·IGNORED (키를 받았다)
        assertTrue(s.paired);
        assertEquals(Boolean.TRUE, s.pairedOnce);
        r.keyRejected();
        r.pairingStarted();
        r.pairingEnded(false);
        r.monitorRemoved();
        assertFalse(s.paired);
        assertEquals(Boolean.TRUE, s.pairedOnce, "풀리고 페어링에 실패해도 남는다");
    }
}
