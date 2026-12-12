package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.media.BlockReasons.Grade;
import io.github.gjaku1031.pocketop.media.BlockReasons.Source;
import io.github.gjaku1031.pocketop.media.MediaInUse.Kind;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

/** 막힘 까닭 (#460): 장치마다 까닭을 여럿 따로 켜고 끄고, 머리줄에는 사용자가 고칠 것부터 */
class BlockReasonsTest {
    private static final String CALL = "통화 중 — 마이크 꺼짐";

    @AfterEach void 끔() {
        for (Source s : Source.values()) MediaInUse.unblock(s);
        MediaInUse.note(Kind.MIC, null);
        MediaInUse.note(Kind.CAMERA, null);
        MediaInUse.set(Kind.MIC, false);
    }

    @Test void 권한_없음과_통화_중이면_권한부터_풀리면_통화_중() {
        MediaInUse.block(Source.MIC_PERMISSION, Grade.PERMISSION, BlockReasons.permission(Kind.MIC));
        MediaInUse.block(Source.MIC_RECORD, Grade.BUSY, CALL);
        assertEquals("마이크 권한 없음 — 설정에서 허용", MediaInUse.now().micBlocked, "나중에 온 통화 중이 권한 없음을 덮지 않는다");
        MediaInUse.unblock(Source.MIC_PERMISSION);
        assertEquals(CALL, MediaInUse.now().micBlocked, "권한이 풀리면 남은 까닭이 보인다");
        MediaInUse.unblock(Source.MIC_RECORD);
        assertNull(MediaInUse.now().micBlocked, "통화가 끝나면 까닭 없음");
    }

    @Test void 등급은_권한_장치_다른_앱_차례() {
        BlockReasons r = new BlockReasons();
        r.set(Source.MIC_RECORD, Grade.BUSY, CALL);
        assertEquals(CALL, r.shown());
        r.set(Source.MIC_SOURCE, Grade.DEVICE, "마이크 장치 없음 — 데스크탑을 다시 켜 주세요");
        assertEquals("마이크 장치 없음 — 데스크탑을 다시 켜 주세요", r.shown(), "장치 없음·열지 못함이 다른 앱·통화 중보다 앞");
        r.set(Source.MIC_PERMISSION, Grade.PERMISSION, BlockReasons.permission(Kind.MIC));
        assertEquals("마이크 권한 없음 — 설정에서 허용", r.shown(), "권한 없음이 맨 앞");
        r.clear(Source.MIC_PERMISSION);
        assertEquals("마이크 장치 없음 — 데스크탑을 다시 켜 주세요", r.shown());
        r.clear(Source.MIC_SOURCE);
        assertEquals(CALL, r.shown());
    }

    @Test void 같은_자리가_다시_켜면_글을_바꾼다() {
        // 마이크 녹음 자리는 통화 중 ↔ 다른 앱을 오간다: 둘이 쌓이지 않는다
        BlockReasons r = new BlockReasons();
        r.set(Source.MIC_RECORD, Grade.BUSY, CALL);
        r.set(Source.MIC_RECORD, Grade.BUSY, "다른 앱이 마이크를 씀 — 마이크 꺼짐");
        assertEquals("다른 앱이 마이크를 씀 — 마이크 꺼짐", r.shown());
        r.clear(Source.MIC_RECORD);
        assertNull(r.shown());
    }

    @Test void 같은_등급이면_먼저_켜진_것() {
        BlockReasons r = new BlockReasons();
        r.set(Source.CAMERA_DENIED, Grade.PERMISSION, "가");
        r.set(Source.CAMERA_SESSION, Grade.PERMISSION, "나");
        assertEquals("가", r.shown());
    }

    @Test void 대신_씀은_까닭_뒤에_늘_붙는다() {
        MediaInUse.set(Kind.MIC, true, "chrome");
        MediaInUse.note(Kind.MIC, "고른 마이크 없음 — 폰 마이크");
        MediaInUse.block(Source.MIC_RECORD, Grade.BUSY, CALL);
        assertEquals(List.of("마이크 사용 중 · chrome", CALL, "고른 마이크 없음 — 폰 마이크"), MediaInUse.now().lines());
        List<MediaInUse.Item> items = MediaInUse.now().items();
        assertEquals(CALL, items.get(1).text);
        assertEquals("고른 마이크 없음 — 폰 마이크", items.get(2).text);
        MediaInUse.unblock(Source.MIC_RECORD);
        assertEquals(List.of("마이크 사용 중 · chrome", "고른 마이크 없음 — 폰 마이크"), MediaInUse.now().lines(), "막힘이 풀려도 대신 씀은 그대로");
    }

    @Test void 권한_없음_글에는_할_일() {
        assertEquals("마이크 권한 없음 — 설정에서 허용", BlockReasons.permission(Kind.MIC));
        assertEquals("카메라 권한 없음 — 설정에서 허용", BlockReasons.permission(Kind.CAMERA));
    }
}
