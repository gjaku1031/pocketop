package io.github.gjaku1031.pocketop.clip;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 폰 클립보드를 가운데 둔 나르기: 고리 막기·크기 제한·새로 붙은 쪽 (#87) */
class ClipRelayTest {
    static final class FakeOut implements ClipRelay.Out {
        final List<String> sent = new ArrayList<>();
        final List<String> logs = new ArrayList<>();
        /** 스트림 중인가 (PC 에 보낼 수 있나) */
        boolean streaming;
        /** 데스크탑 보내기가 실패한다 (너무 큰 글이 Binder 한도에 걸림 등, #371) */
        boolean desktopFails;
        /** PC 보내기의 delivered 를 곧바로 부르지 않고 쥔다 (네트워크가 끝나기 전, #371) */
        boolean pcLater;
        final List<Runnable> pcPending = new ArrayList<>();
        /** 폰에 넣기를 곧바로 끝내지 않고 쥔다 (#407: 셸 uid 상주를 거쳐 늦게 끝난다) */
        boolean phoneLater;
        final List<String> phonePending = new ArrayList<>();
        /** 폰에 마지막으로 넣으라고 한 글이 비밀인가: 안드로이드가 그 표시를 그대로 돌려준다 */
        boolean phoneSecret;
        /** 안드로이드가 바뀜마다 적는 때 */
        long clock = 100;
        /** 폰 클립보드: 넣으면 안드로이드처럼 바뀜을 알린다 */
        ClipRelay relay;
        @Override public void send(ClipRelay.Side to, String text, boolean secret, Runnable delivered) {
            if (to == ClipRelay.Side.PC && !streaming) return;
            sent.add(to + " " + text + (secret ? " (비밀)" : ""));
            if (to == ClipRelay.Side.DESKTOP && desktopFails) return;
            if (to == ClipRelay.Side.PC && pcLater) pcPending.add(delivered);
            else delivered.run();
        }
        @Override public void toPhone(String text, boolean secret) {
            sent.add("PHONE " + text + (secret ? " (비밀)" : ""));
            phoneSecret = secret;
            if (phoneLater) { phonePending.add(text); return; }
            land(text);
        }
        /** 넣기가 끝났다: 안드로이드처럼 바뀜 알림이 되돌아오고, 허브가 끝을 알린다 */
        void land(String text) {
            relay.phoneChanged(new ClipRelay.Copied(text, phoneSecret, clock));   // OnPrimaryClipChangedListener 가 되돌아온다
            relay.phonePut(text, true);
        }
        @Override public void log(String line) { logs.add(line); }
    }

    private final FakeOut out = new FakeOut();
    private final ClipRelay relay = new ClipRelay(out);
    { out.relay = relay; }

    @Test void 폰에서_복사하면_데스크탑에_간다_PC는_스트림중에만() {
        relay.phoneChanged("안녕 hello");
        assertEquals(List.of("DESKTOP 안녕 hello"), out.sent);
        out.streaming = true;
        relay.sideUp(ClipRelay.Side.PC, null);   // 스트림 시작, 못 읽음: 마지막으로 본 것을 한 번
        assertEquals(List.of("DESKTOP 안녕 hello", "PC 안녕 hello"), out.sent);
    }

    @Test void 데스크탑_복사는_폰에_넣고_되돌려_보내지_않는다() {
        out.streaming = true;
        relay.fromDesktop("데스크탑 글");
        // 폰에 넣으면 폰이 바뀜을 알리지만 데스크탑에는 다시 가지 않고, PC 에는 간다
        assertEquals(List.of("PHONE 데스크탑 글", "PC 데스크탑 글"), out.sent);
        assertTrue(out.logs.stream().anyMatch(l -> l.startsWith("데스크탑: 같은 글")));
    }

    @Test void 같은_글이_다시_와도_보내지_않는다() {
        out.streaming = true;
        relay.phoneChanged("a");
        relay.phoneChanged("a");   // 포커스를 다시 얻어 읽음
        assertEquals(List.of("DESKTOP a", "PC a"), out.sent);
        relay.fromDesktop("a");    // 데스크탑이 같은 글을 복사: 폰에 넣지 않는다
        assertEquals(List.of("DESKTOP a", "PC a"), out.sent);
    }

    @Test void 스트림이_아닐때_못보낸_글은_시작할때_간다() {
        relay.phoneChanged("x");
        relay.phoneChanged("y");
        out.streaming = true;
        relay.sideUp(ClipRelay.Side.PC, new ClipRelay.Copied("y", false, 0));
        assertEquals(List.of("DESKTOP x", "DESKTOP y", "PC y"), out.sent);
    }

    @Test void 스트림_시작때_읽은_글이_새것이면_그것만_간다() {
        relay.phoneChanged("옛 글");
        out.streaming = true;
        relay.sideUp(ClipRelay.Side.PC, new ClipRelay.Copied("새 글", false, 0));   // Pocketop 이 뒤에 있는 동안 바뀌었다
        assertEquals(List.of("DESKTOP 옛 글", "DESKTOP 새 글", "PC 새 글"), out.sent);
    }

    @Test void 다시_붙으면_같은_글이라도_한번_보낸다() {
        out.streaming = true;
        relay.phoneChanged("z");
        relay.sideUp(ClipRelay.Side.PC, new ClipRelay.Copied("z", false, 0));   // 새 스트림: PC 가 무엇을 갖는지 모른다
        assertEquals(List.of("DESKTOP z", "PC z", "PC z"), out.sent);
    }

    @Test void 일MiB를_넘으면_보내지_않는다() {
        String ok = "a".repeat(ClipRelay.MAX_BYTES);
        String big = "가".repeat(ClipRelay.MAX_BYTES / 3 + 1);   // 한글은 3바이트
        relay.phoneChanged(big);
        relay.fromDesktop(big);
        assertEquals(List.of(), out.sent);
        assertTrue(out.logs.stream().allMatch(l -> !l.contains("가")), "로그에 글 내용이 없다");
        relay.phoneChanged(ok);
        assertEquals(1, out.sent.size());
    }

    // ================= PC → 폰 (#394) =================
    @Test void PC_글은_폰과_데스크탑에_가고_PC_로_되돌려_보내지_않는다() {
        out.streaming = true;
        relay.fromPc("PC 에서 복사한 한글 글");
        // 폰에 넣으면 폰이 바뀜을 알리지만 PC 에는 다시 가지 않는다
        assertEquals(List.of("PHONE PC 에서 복사한 한글 글", "DESKTOP PC 에서 복사한 한글 글"), out.sent);
        assertTrue(out.logs.contains("PC → 폰 클립보드 14자"), out.logs.toString());
        assertTrue(out.logs.stream().noneMatch(l -> l.contains("한글")), "로그에 글 내용이 없다");
    }

    @Test void PC_글이_폰과_같으면_넣지_않는다() {
        out.streaming = true;
        relay.phoneChanged("같은 글");
        relay.fromPc("같은 글");   // 폰 → PC 로 보낸 것을 다시 가져왔다
        assertEquals(List.of("DESKTOP 같은 글", "PC 같은 글"), out.sent);
    }

    @Test void PC_글이_일MiB를_넘거나_비면_버린다() {
        out.streaming = true;
        relay.fromPc("가".repeat(ClipRelay.MAX_BYTES / 3 + 1));
        relay.fromPc("");
        relay.fromPc(null);
        assertEquals(List.of(), out.sent);
        assertTrue(out.logs.stream().allMatch(l -> !l.contains("가")), "로그에 글 내용이 없다");
    }

    @Test void PC_의_CRLF_는_LF_로_바꿔_왕복한_여러_줄_글이_같은_글이다() {
        out.streaming = true;
        relay.phoneChanged("a\nb");             // 폰 → PC
        relay.fromPc("a\r\nb");                 // Apollo 는 Windows 클립보드를 CRLF 그대로 준다
        assertEquals(List.of("DESKTOP a\nb", "PC a\nb"), out.sent);
        relay.fromPc("c\r\nd");
        assertEquals("c\nd", relay.phone());
        assertTrue(out.sent.contains("PHONE c\nd"), out.sent.toString());
    }

    @Test void 폰에서_새로_복사했으면_PC_의_예전_글이_덮지_않는다() {
        out.streaming = true;
        relay.fromPc("PC 옛 글");
        out.streaming = false;                    // PC 에 보내지 못한 사이 (보내기가 아직 닿지 않음)
        assertTrue(relay.phoneChanged("폰 새 글"), "새 폰 글");
        assertFalse(relay.phoneChanged("폰 새 글"), "같은 폰 글");
        out.sent.clear();
        relay.fromPc("PC 옛 글");                 // PC 클립보드는 그대로다
        assertEquals(List.of(), out.sent);
        assertEquals("폰 새 글", relay.phone());
        relay.fromPc("PC 새 글");                 // PC 에서 다시 복사했다
        assertEquals("PC 새 글", relay.phone());
    }

    @Test void PC_가_받지_못한_폰의_새_글을_PC_의_옛_글이_덮지_않는다() {
        out.streaming = true;
        out.pcLater = true;                       // PC 가 받지 않는다: delivered 가 오지 않는다
        relay.phoneChanged("폰 새 글");           // 뒤에 있는 동안 상주에게서 들었다
        assertFalse(relay.phoneChanged("폰 새 글"), "돌아와서 읽으니 이미 아는 글이라 PC 에서 가져온다");
        out.sent.clear();
        relay.fromPc("PC 옛 글");
        assertEquals("폰 새 글", relay.phone());
        assertEquals(List.of(), out.sent, "폰과 데스크탑의 새 글이 그대로다");
        relay.fromPc("PC 옛 글");                 // 또 돌아왔다
        assertEquals(List.of(), out.sent);
        relay.fromPc("PC 새 글");                 // 그 뒤에 PC 에서 복사한 것은 새 글이 분명하다
        assertEquals("PC 새 글", relay.phone());
        assertEquals(List.of("PHONE PC 새 글", "DESKTOP PC 새 글"), out.sent);
    }

    @Test void 새로_붙은_PC_의_옛_글도_받지_못한_폰_글을_덮지_않는다() {
        out.streaming = true;
        out.pcLater = true;
        relay.phoneChanged("폰 글");
        relay.fromPc("앞 PC 의 글");
        relay.sideUp(ClipRelay.Side.PC, new ClipRelay.Copied("폰 글", false, 0));  // 다른 PC 일 수 있다: 앞에서 견준 것은 쓸 수 없다
        out.sent.clear();
        relay.fromPc("새 PC 의 옛 글");
        assertEquals("폰 글", relay.phone());
        assertEquals(List.of(), out.sent);
    }

    @Test void 실패한_전송은_기록하지_않아_다시_복사하면_다시_간다() {
        // #371: 실패도 '보냄'으로 기록하면 같은 글을 다시 복사해도 데스크탑에 다시 가지 않았다
        out.desktopFails = true;
        relay.phoneChanged("큰 글");
        out.desktopFails = false;
        relay.phoneChanged("큰 글");             // 사용자가 다시 복사했다
        assertEquals(List.of("DESKTOP 큰 글", "DESKTOP 큰 글"), out.sent);
        relay.phoneChanged("큰 글");             // 이번엔 닿았으니 또 보내지 않는다
        assertEquals(2, out.sent.size());
    }

    @Test void PC_는_받았다는_알림이_온_뒤에야_기록한다() {
        out.streaming = true;
        out.pcLater = true;
        relay.phoneChanged("글");
        relay.phoneChanged("글");                // 아직 닿지 않았다: 한 번 더 보낸다 (같은 글이라 해가 없다)
        assertEquals(List.of("DESKTOP 글", "PC 글", "PC 글"), out.sent);
        out.pcPending.forEach(Runnable::run);
        out.sent.clear();
        relay.phoneChanged("글");
        assertEquals(List.of(), out.sent);
        assertTrue(out.logs.contains("폰 클립보드 → 문라이트 PC 1자"), out.logs.toString());
    }

    @Test void PC_가_받지_않으면_다음_복사에_다시_보낸다() {
        out.streaming = true;
        out.pcLater = true;
        relay.phoneChanged("글");
        out.pcPending.clear();                    // Apollo 가 아니거나 HTTP 실패: delivered 가 오지 않는다
        out.sent.clear();
        relay.phoneChanged("글");
        assertEquals(List.of("PC 글"), out.sent);
    }

    @Test void 앞_연결로_보낸_것이_늦게_닿아도_새_연결에는_기록하지_않는다() {
        out.streaming = true;
        out.pcLater = true;
        relay.phoneChanged("글");
        Runnable old = out.pcPending.remove(0);
        relay.sideUp(ClipRelay.Side.PC, null);    // 스트림이 다시 붙었다: 폰 글을 다시 보낸다
        old.run();                                // 앞 스트림으로 보낸 것의 늦은 알림
        out.sent.clear();
        relay.phoneChanged("글");
        assertEquals(List.of("PC 글"), out.sent, "새 연결의 PC 는 아직 받았다고 모른다");
        out.pcPending.get(out.pcPending.size() - 1).run();
        out.sent.clear();
        relay.phoneChanged("글");
        assertEquals(List.of(), out.sent);
    }

    @Test void 넣는_중에_또_복사하면_앞_글의_늦은_알림이_데스크탑에_되돌아가지_않는다() {
        // #407: 셸 길은 늦게 끝난다. 앞 글을 넣었다는 알림이 뒷 글을 넣기 전에 와도 앞 글을 데스크탑에 보내 뒷 글을 덮지 않는다
        out.phoneLater = true;
        relay.fromDesktop("앞 글");
        relay.fromDesktop("뒷 글");
        out.land(out.phonePending.get(0));
        out.land(out.phonePending.get(1));
        assertEquals(List.of("PHONE 앞 글", "PHONE 뒷 글"), out.sent, "데스크탑에 되돌려 보내지 않는다");
        assertEquals("뒷 글", relay.phone());
        assertTrue(out.logs.contains("폰 클립보드 바뀜 3자: Pocketop 이 넣는 중이라 옛 글로 보고 건너뜀"), out.logs.toString());
    }

    @Test void 넣기가_끝난_뒤에는_같은_글도_사용자의_복사로_본다() {
        out.phoneLater = true;
        relay.fromDesktop("앞 글");
        relay.fromDesktop("뒷 글");
        out.land(out.phonePending.get(0));
        out.land(out.phonePending.get(1));
        out.sent.clear();
        relay.phoneChanged("앞 글");             // 사용자가 폰에서 앞 글을 다시 복사했다
        assertEquals(List.of("DESKTOP 앞 글"), out.sent);
    }

    @Test void 넣기_끝이_바뀜_알림보다_먼저_와도_앞_글이_되돌아가지_않는다() {
        // 리뷰 (a): 앞 글의 넣기 끝(phonePut)이 먼저, 그 글의 바뀜 알림이 뒤에 — 뒷 글은 아직 넣는 중
        out.phoneLater = true;
        relay.fromDesktop("앞 글");
        relay.fromDesktop("뒷 글");
        relay.phonePut("앞 글", true);
        relay.phoneChanged("앞 글");
        assertEquals(List.of("PHONE 앞 글", "PHONE 뒷 글"), out.sent);
        assertEquals("뒷 글", relay.phone());
    }

    @Test void 넣는_중에_포커스를_얻어_읽은_옛_글은_퍼뜨리지_않는다() {
        // 리뷰 (b): focused → sync 가 아직 바뀌기 전의 폰 글을 읽는다
        out.streaming = true;
        relay.phoneChanged("옛 글");
        out.sent.clear();
        out.phoneLater = true;
        relay.fromDesktop("새 글");
        assertFalse(relay.phoneChanged("옛 글"), "새 폰 글로 보지 않는다");
        assertEquals(List.of("PHONE 새 글"), out.sent, "데스크탑·PC 에 옛 글을 보내지 않는다");
        assertEquals("새 글", relay.phone());
        out.land("새 글");
        assertEquals(List.of("PHONE 새 글", "PC 새 글"), out.sent, "넣은 뒤 알림으로 PC 에 간다, 데스크탑엔 되돌리지 않는다");
    }

    @Test void 폰에_넣지_못하면_폰_글을_모른다로_되돌린다() {
        // #371 과 같은 원칙: 셸 길·앱 길 모두 실패했으면 '폰이 그 글을 가졌다' 고 적어 두지 않는다
        out.phoneLater = true;
        relay.phoneChanged("옛 글");
        relay.fromDesktop("새 글");
        relay.phonePut("새 글", false);
        assertEquals(null, relay.phone());
        assertTrue(out.logs.contains("폰 클립보드에 넣지 못함 3자: 폰 글을 모른다로 되돌림"), out.logs.toString());
        out.sent.clear();
        assertTrue(relay.phoneChanged("옛 글"), "다시 읽은 실제 폰 글은 새 글로 본다");
    }

    @Test void 빈_글은_무시() {
        relay.phoneChanged((String) null);
        relay.phoneChanged("");
        relay.fromDesktop("");
        assertEquals(List.of(), out.sent);
    }

    @Test void utf8_길이() {
        for (String s : new String[]{"abc", "한글", "é", "😀", "a😀가", "\ud800"}) {
            int want = s.equals("\ud800") ? 3 : s.getBytes(StandardCharsets.UTF_8).length;
            assertEquals(want, ClipRelay.utf8Length(s), s);
        }
    }

    // ================= 비밀 표시 =================
    @Test void 비밀이라는_표시를_폰까지_나른다() {
        relay.fromDesktop("암호", true);
        assertEquals("PHONE 암호 (비밀)", out.sent.get(0));
        assertTrue(out.logs.stream().noneMatch(l -> l.contains("암호")));
    }

    /** 열일곱 글자 */
    private static final String PASSWORD = "correct-horse-key";

    private boolean copiedOnPhone(String text, boolean secret, long at) { return relay.phoneChanged(new ClipRelay.Copied(text, secret, at)); }

    @Test void 폰의_비밀은_표시와_함께_가고_로그에는_길이도_없다() {
        out.streaming = true;
        copiedOnPhone(PASSWORD, true, 1);
        assertEquals(List.of("DESKTOP " + PASSWORD + " (비밀)", "PC " + PASSWORD + " (비밀)"), out.sent);
        relay.fromPc(PASSWORD);
        relay.fromDesktop(PASSWORD, true);
        out.phoneLater = true;
        relay.fromDesktop("새 글");
        copiedOnPhone(PASSWORD, true, 1);   // 넣는 중에 읽은 옛 글
        relay.phonePut("새 글", true);
        relay.fromDesktop(PASSWORD, true);
        relay.phonePut(PASSWORD, false);
        copiedOnPhone(PASSWORD.repeat(ClipRelay.MAX_BYTES / 17 + 1), true, 2);
        assertTrue(out.logs.stream().noneMatch(l -> l.contains("horse") || l.contains("17") || l.contains("바이트")), out.logs.toString());
    }

    @Test void 비밀은_복사할_때마다_한_번만_데스크탑에_간다() {
        out.desktopFails = true;                // 데스크탑이 아직 없다: GuiLink 가 쥐었다가 뜰 때 한 번 넣는다
        assertTrue(copiedOnPhone(PASSWORD, true, 1));
        out.desktopFails = false;
        assertFalse(copiedOnPhone(PASSWORD, true, 1), "앞으로 와서 읽었을 뿐이다");
        assertEquals(List.of("DESKTOP " + PASSWORD + " (비밀)"), out.sent);
        assertTrue(copiedOnPhone(PASSWORD, true, 2), "다시 복사했다: 데스크탑은 그사이 다시 떠서 잃었을 수 있다");
        assertEquals(2, out.sent.size());
        copiedOnPhone(PASSWORD, false, 3);
        assertEquals("DESKTOP " + PASSWORD, out.sent.get(2), "이제 비밀이 아니다");
    }

    @Test void 데스크탑의_비밀은_폰에서_다시_복사할_때만_돌아간다() {
        relay.fromDesktop(PASSWORD, true);      // 넣은 것의 바뀜 알림까지 온다
        assertFalse(copiedOnPhone(PASSWORD, true, out.clock));
        assertEquals(List.of("PHONE " + PASSWORD + " (비밀)"), out.sent);
        assertTrue(copiedOnPhone(PASSWORD, true, out.clock + 1));
        assertEquals("DESKTOP " + PASSWORD + " (비밀)", out.sent.get(1));
    }

    @Test void PC_가_돌려준_비밀은_표시를_되찾는다() {
        copiedOnPhone(PASSWORD, true, 1);
        copiedOnPhone("다른 글", false, 2);
        relay.fromPc("옛 PC 글");
        relay.fromPc(PASSWORD);
        assertTrue(out.sent.contains("PHONE " + PASSWORD + " (비밀)"), out.sent.toString());
        assertEquals("DESKTOP " + PASSWORD + " (비밀)", out.sent.get(out.sent.size() - 1));
    }
}
