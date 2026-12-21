package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.media.MediaInUse.Kind;
import io.github.gjaku1031.pocketop.media.MediaInUse.Snapshot;
import io.github.gjaku1031.pocketop.text.ShownText;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** 카메라·마이크 사용 중 (#420): 머리줄 글과 바뀜 알림 */
class MediaInUseTest {
    private static final ShownText CALL = ShownText.of(R.string.block_mic_call);

    @AfterEach void 끔() {
        MediaInUse.set(Kind.CAMERA, false); MediaInUse.set(Kind.MIC, false);
        for (BlockReasons.Source s : BlockReasons.Source.values()) MediaInUse.unblock(s);
        MediaInUse.note(Kind.CAMERA, null); MediaInUse.note(Kind.MIC, null);
    }

    @Test void 머리줄_글은_연_것만_연_프로그램과() {
        assertEquals(List.of(), Snapshot.NONE.lines());
        assertEquals(List.of("마이크 사용 중 · chrome"), new Snapshot(false, true, null, "chrome", null, null).lines());
        assertEquals(List.of("카메라 사용 중"), new Snapshot(true, false, null, null, null, null).lines(), "이름을 모르면 이름 없이");
        assertEquals(List.of("카메라·마이크 사용 중 · chrome"), new Snapshot(true, true, "chrome", "chrome", null, null).lines(), "같은 이름은 한 번");
        assertEquals(List.of("카메라·마이크 사용 중 · chrome, obs"), new Snapshot(true, true, "chrome", "obs", null, null).lines());
    }

    @Test void 막힌_까닭은_사용_중_뒤에() {
        Snapshot s = new Snapshot(false, true, null, "chrome", null, CALL);
        assertEquals(List.of("마이크 사용 중 · chrome", "통화 중 — 마이크 꺼짐"), s.lines());
        assertEquals(List.of("카메라 권한 없음 — 설정에서 허용"), new Snapshot(false, false, null, null, BlockReasons.permission(Kind.CAMERA), null).lines(), "쓰지 않아도 막힘은 알린다");
    }

    @Test void 값이_바뀔_때만_알린다() {
        AtomicInteger n = new AtomicInteger();
        Runnable r = n::incrementAndGet;
        MediaInUse.addObserver(r);
        try {
            MediaInUse.set(Kind.MIC, true, "chrome");
            MediaInUse.set(Kind.MIC, true, "chrome");
            assertEquals(1, n.get(), "같은 값은 다시 알리지 않는다");
            assertTrue(MediaInUse.now().mic);
            assertFalse(MediaInUse.now().camera, "종류마다 따로");
            MediaInUse.set(Kind.MIC, true, "kdenlive");
            assertEquals(2, n.get(), "연 프로그램이 바뀌면 알린다");
            MediaInUse.block(BlockReasons.Source.MIC_RECORD, BlockReasons.Grade.BUSY, CALL);
            MediaInUse.set(Kind.MIC, false, "무시");
            assertEquals(4, n.get());
            assertEquals(null, MediaInUse.now().micApp, "그만이면 이름도 지운다");
        } finally {
            MediaInUse.removeObserver(r);
        }
        MediaInUse.set(Kind.CAMERA, true);
        assertEquals(4, n.get(), "뗀 뒤에는 부르지 않는다");
    }

    @Test void 골라서_끈_것은_사용_중이_아니고_따로_알린다() {
        MediaInUse.muted(Kind.MIC, "chrome");
        assertFalse(MediaInUse.now().mic, "무음이면 폰 마이크를 열지 않는다 (초록 점 없음)");
        assertEquals(List.of("마이크 무음 · chrome"), MediaInUse.now().lines());
        MediaInUse.muted(Kind.CAMERA, "chrome");
        assertEquals(List.of("카메라 꺼짐·마이크 무음 · chrome"), MediaInUse.now().lines());
        MediaInUse.set(Kind.CAMERA, true, "chrome");
        assertEquals(List.of("카메라 사용 중 · chrome", "마이크 무음 · chrome"), MediaInUse.now().lines(), "쓰기 시작하면 꺼짐을 지운다");
        MediaInUse.set(Kind.MIC, false);
        assertFalse(MediaInUse.now().micOff, "그만이면 무음도 지운다");
    }

    @Test void 대신_쓰는_알림은_막힘과_따로() {
        MediaInUse.set(Kind.MIC, true, "chrome");
        MediaInUse.note(Kind.MIC, MicChoice.FALLBACK_NOTE);
        MediaInUse.block(BlockReasons.Source.MIC_RECORD, BlockReasons.Grade.BUSY, CALL);
        assertEquals(List.of("마이크 사용 중 · chrome", "통화 중 — 마이크 꺼짐", "고른 마이크 없음 — 폰 마이크"), MediaInUse.now().lines());
        MediaInUse.unblock(BlockReasons.Source.MIC_RECORD);
        assertEquals(MicChoice.FALLBACK_NOTE, MediaInUse.now().micNote, "막힘이 풀려도 대신 쓰는 것은 그대로");
    }

    @Test void 화면_토막은_아이콘과_상태() {
        MediaInUse.Snapshot both = new MediaInUse.Snapshot(true, true, false, false, "chrome", "chrome", CALL, CALL, null, MicChoice.FALLBACK_NOTE);
        List<MediaInUse.Item> items = both.items();
        assertEquals(3, items.size(), items.toString());
        assertEquals(List.of(Kind.CAMERA, Kind.MIC), items.get(0).kinds);
        assertEquals(MediaInUse.Tone.LIVE, items.get(0).tone);
        assertEquals("chrome", items.get(0).text, "같은 프로그램은 한 번");
        assertEquals(List.of(Kind.CAMERA, Kind.MIC), items.get(1).kinds, "같은 까닭이면 아이콘 둘에 글 하나");
        assertEquals(MediaInUse.Tone.BLOCKED, items.get(1).tone);
        assertEquals(List.of(), items.get(2).kinds, "대신 씀은 글만, 까닭 뒤에");
        MediaInUse.Item off = new MediaInUse.Snapshot(false, false, false, true, null, "chrome", null, null, null, null).items().get(0);
        assertEquals(MediaInUse.Tone.OFF, off.tone);
        assertEquals(MediaInUse.glyph(Kind.MIC, true), off.icons(), "골라서 끄면 빗금 아이콘");
        assertEquals(0xF036D, MediaInUse.glyph(Kind.MIC, true).codePointAt(0));
        assertEquals(0xF0100, MediaInUse.glyph(Kind.CAMERA, false).codePointAt(0));
        assertEquals(List.of(), MediaInUse.Snapshot.NONE.items());
    }
}
