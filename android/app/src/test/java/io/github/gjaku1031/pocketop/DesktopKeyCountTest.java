package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.input.GuestKeys;
import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.input.KeyRoute;
import io.github.gjaku1031.pocketop.input.TypingScript;
import io.github.gjaku1031.pocketop.monitorapp.DesktopApp;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.monitorapp.MonitorNotice;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 데스크탑으로 가는 키를 단계마다 센다 (#98): 사람이 치는 순서({@link TypingScript})를 데스크탑 adapter 에 넣고,
 * 들어온 누름·뗌과 게스트에 닿은 누름·뗌({@link GuestKeys})을 견준다. 빠진 누름과 게스트가 혼자 만든 반복이 없어야 한다.
 */
class DesktopKeyCountTest {
    private final GuestKeys guest = new GuestKeys();
    private final HangulInput hangul = new HangulInput(on -> { });
    /** 조합기가 내보낸 글자 수 */
    private int committed;
    /** 데스크탑에 글자를 받을 입력란이 있다 (pocketop-ime.active) */
    private boolean field = true;
    /** 조합 중 글자 (없으면 "") */
    private String composing = "";
    private final HangulInput.Composition text = hangul.open(new HangulInput.Output() {
        @Override public void commit(String t) { committed += t.length(); }
        @Override public void preedit(String c) { composing = c; }
        @Override public boolean acceptsText() { return field; }
    });
    private final DesktopApp desktop = new DesktopApp(new DesktopApp.Compositor() {
        @Override public void key(int scan, boolean down) { guest.key(scan, down); }
        @Override public void quit() { }
        @Override public void restart() { }
        @Override public void desktopWanted(boolean on) { }
        @Override public io.github.gjaku1031.pocketop.gui.GuiClient client() { return null; }
        @Override public void readNotice(MonitorNotice.State st) { }
    }, text);

    /** 들어온 손가락 누름·뗌 */
    private int fingerDowns, fingerUps;

    private void feed(List<TypingScript.Ev> script) {
        for (TypingScript.Ev e : script) feed(e);
    }

    private void feed(TypingScript.Ev e) {
        guest.advance(e.timeMs);
        if (e.physical() && e.down) { fingerDowns++; guest.finger(e.scan, true); }
        desktop.key(KeyRoute.Kind.GUI, new MonitorApps.Key(0, e.scan, 1, e.down, !e.down, e.repeat, 0, e.timeMs, 0, e.hangulKey()));
        if (e.physical() && !e.down) { fingerUps++; guest.finger(e.scan, false); }
    }

    /** 다 치고 손을 뗀 뒤 3초: 눌린 채 남은 키가 있으면 게스트가 그동안 반복한다 */
    private void rest(List<TypingScript.Ev> script) {
        guest.advance(script.get(script.size() - 1).timeMs + 3000);
    }

    private String counts() {
        return "들어온 누름 " + fingerDowns + "·뗌 " + fingerUps + " → 게스트에 닿은 누름 " + guest.downs + "·뗌 " + guest.ups
                + ", 조합기가 낸 글자 " + committed + " | 뗌이 안 간 횟수 " + guest.unpaired + " (백스페이스 " + guest.unpairedBackspace
                + "), 버려진 누름(빠짐) " + guest.droppedDowns + ", 게스트 혼자 반복(더 들어감) " + guest.phantomRepeats
                + ", 끝에 눌린 채 " + guest.held();
    }

    @ParameterizedTest
    @EnumSource(TypingScript.Mode.class)
    void 만_번을_쳐도_빠지거나_더_들어가는_키가_없다(TypingScript.Mode mode) {
        if (mode == TypingScript.Mode.HANGUL) hangul.setHangul(true);
        List<TypingScript.Ev> script = TypingScript.make(mode, 10_000, 98);
        feed(script);
        rest(script);

        String counts = mode + ": " + counts();
        assertEquals(0, guest.unpaired, counts);
        assertEquals(0, guest.droppedDowns, counts);
        assertEquals(0, guest.phantomRepeats, counts);
        assertEquals(0, guest.held(), counts);
        assertEquals(guest.downs, guest.ups, counts);
        assertEquals(fingerDowns, fingerUps, counts);
    }

    /** 키 사건 하나 (수식키 상태는 held 로) */
    private void key(long timeMs, int scan, boolean down, int... held) {
        java.util.BitSet mods = new java.util.BitSet();
        for (int h : held) mods.set(h);
        feed(TypingScript.ev(timeMs, scan, down, mods));
    }

    @Test
    void 한글_모드에서_백스페이스를_떼기_전에_글자를_쳐도_백스페이스가_게스트에_눌린_채_남지_않는다() {
        hangul.setHangul(true);
        key(0, TypingScript.BACKSPACE, true);          // 조합 중이 아니다: 게스트로 간다
        key(60, TypingScript.scan('r'), true);          // ㄱ: 조합이 시작된다
        key(90, TypingScript.BACKSPACE, false);         // 이 뗌이 '조합 중 백스페이스' 로 먹히면 안 된다
        key(130, TypingScript.scan('r'), false);
        guest.advance(3000);

        assertEquals(0, guest.held(), counts());
        assertEquals(0, guest.phantomRepeats, counts());
    }

    @Test
    void 한글_모드에서_수식키를_먼저_떼도_글자가_게스트에_눌린_채_남지_않는다() {
        hangul.setHangul(true);
        key(0, TypingScript.CTRL, true, TypingScript.CTRL);
        key(50, TypingScript.scan('c'), true, TypingScript.CTRL);
        key(90, TypingScript.CTRL, false);
        key(120, TypingScript.scan('c'), false);        // Ctrl 이 없어 한글 자모의 뗌으로 보인다
        guest.advance(3000);

        assertEquals(0, guest.held(), counts());
        assertEquals(0, guest.phantomRepeats, counts());
    }

    @Test
    void 수식키를_먼저_뗀_뒤에_온_반복은_한글로_조합하지_않는다() {
        hangul.setHangul(true);
        key(0, TypingScript.CTRL, true, TypingScript.CTRL);
        key(50, TypingScript.scan('c'), true, TypingScript.CTRL);   // Ctrl+C: 게스트로 간다
        key(90, TypingScript.CTRL, false);
        // c 를 쥐고 있으면 안드로이드가 Ctrl 없는 c 의 반복을 준다: 게스트에 눌린 키라 자모(ㅊ)로 조합하면 안 된다
        for (int i = 1; i <= 5; i++) feed(TypingScript.repeat(450 + i * 50L, TypingScript.scan('c'), i, new java.util.BitSet()));
        key(760, TypingScript.scan('c'), false);

        assertEquals(0, committed, counts());
        assertEquals("", composing, counts());
        assertEquals(0, guest.held(), counts());
    }

    @Test
    void 스페이스를_떼기_전에_Ctrl_을_눌러도_스페이스가_게스트에_눌린_채_남지_않는다() {
        key(0, TypingScript.SPACE, true);                              // 영문 모드의 스페이스: 게스트로 간다
        key(60, TypingScript.CTRL, true, TypingScript.CTRL);
        key(100, TypingScript.SPACE, false, TypingScript.CTRL);        // Ctrl 을 쥔 스페이스의 뗌: 한/영 키의 뗌으로 먹히면 안 된다
        key(140, TypingScript.CTRL, false);
        key(400, TypingScript.SPACE, true);                            // 눌린 채 남았다면 이 누름이 버려진다
        key(460, TypingScript.SPACE, false);

        assertEquals(0, guest.droppedDowns, counts());
        assertEquals(0, guest.held(), counts());
        assertEquals(false, hangul.isHangul(), "뗌만으로 한/영이 바뀌지 않는다");
    }

    @Test
    void 뗌을_받지_못한_키를_다시_누르면_게스트에서_먼저_떼어_그_누름이_버려지지_않는다() {
        key(0, TypingScript.scan('a'), true);
        // 손가락은 뗐는데 뗌이 앱에 오지 않았다 (안드로이드가 주지 않음)
        guest.advance(80);
        fingerUps++;
        guest.finger(TypingScript.scan('a'), false);
        key(300, TypingScript.scan('a'), true);
        key(360, TypingScript.scan('a'), false);
        guest.advance(3000);

        assertEquals(0, guest.droppedDowns, counts());
        assertEquals(2, guest.downs, counts());
        assertEquals(2, guest.ups, counts());
        assertEquals(0, guest.held(), counts());
        assertEquals(0, guest.phantomRepeats, counts());
    }

    @Test
    void 글자를_누른_사이에_한글_모드로_바뀌어도_그_글자가_게스트에_눌린_채_남지_않는다() {
        key(0, TypingScript.scan('a'), true);
        hangul.setHangul(true);
        key(80, TypingScript.scan('a'), false);
        guest.advance(3000);

        assertEquals(0, guest.held(), counts());
    }

    @Test
    void 글자를_누른_사이에_입력란이_생겨도_그_글자가_게스트에_눌린_채_남지_않는다() {
        hangul.setHangul(true);
        field = false;
        key(0, TypingScript.scan('a'), true);           // 입력란이 없다: 키 그대로 간다
        field = true;
        key(80, TypingScript.scan('a'), false);
        guest.advance(3000);

        assertEquals(0, guest.held(), counts());
    }
}
