package io.github.gjaku1031.pocketop.gui;

import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_AXIS;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_BUTTON;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_KEY;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_MOVE;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_PHONE_DOWN;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_PHONE_MOVE;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_PHONE_UP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** 데스크탑이 받은 차례를 본다. 입력기의 답은 시험이 준다 */
class InputOrderTest {
    private static final int SPACE = 57, A = 30, C = 46, ENTER = 28, LEFT = 0x110;
    private static final int CTRL = 29, SHIFT = 42;
    private static final int GAP = 20;

    /** 컴포지터와 입력기가 받은 것을 온 차례대로. 빈 'C' 는 물음(?)으로 적는다 */
    private final List<String> got = new ArrayList<>();
    private final List<FakeIme> imes = new ArrayList<>();
    private boolean refuse;
    private InputOrder order = order(60_000);

    private InputOrder order(int stuckMs) {
        return new InputOrder((code, a, b) -> add(name(code, a, b)), () -> {
            if (refuse) throw new IOException("refused");
            FakeIme i = new FakeIme();
            synchronized (got) { imes.add(i); }
            return i;
        }, stuckMs, GAP);
    }

    private static String name(int code, int a, int b) {
        if (code == T_KEY) return a + (b != 0 ? "↓" : "↑");
        if (code == T_BUTTON) return "버튼" + (b != 0 ? "↓" : "↑");
        if (code == T_PHONE_DOWN || code == T_PHONE_UP) return "손" + (code == T_PHONE_DOWN ? "↓" : "↑") + a + "," + b;
        return (code == T_MOVE ? "→" : code == T_AXIS ? "휠" : "손→") + a + "," + b;
    }

    private void add(String what) {
        synchronized (got) {
            got.add(what);
            got.notifyAll();
        }
    }

    private final class FakeIme implements InputOrder.Ime {
        final LinkedBlockingQueue<Integer> answers = new LinkedBlockingQueue<>();
        volatile boolean closed;
        /** 읽지 않는 입력기의 소켓에 더 들어가는 줄의 수. 차면 쓰는 쪽이 막힌다 */
        volatile int room = Integer.MAX_VALUE;
        private final OutputStream output = new ByteArrayOutputStream() {
            @Override public void flush() throws IOException {
                if (--room < 0) {
                    try { new java.util.concurrent.CountDownLatch(1).await(); } catch (InterruptedException e) { throw new IOException(e); }
                }
                for (String l : toString(StandardCharsets.UTF_8).split("\n")) add(l.equals("C") ? "?" : l);
                reset();
            }
        };

        @Override public InputStream input() {
            return new InputStream() {
                @Override public int read() throws IOException {
                    try { return answers.take(); } catch (InterruptedException e) { throw new IOException(e); }
                }
                @Override public int read(byte[] b, int off, int len) throws IOException {
                    int v = read();
                    if (v < 0) return -1;
                    b[off] = (byte) v;
                    return 1;
                }
            };
        }

        @Override public OutputStream output() throws IOException {
            if (closed) throw new IOException("broken pipe");
            return output;
        }

        void answer() { answers.add((int) 'k'); answers.add((int) '\n'); }
        /** 입력기가 죽었다 */
        void die() { closed = true; answers.add(-1); }
        @Override public void close() { closed = true; }
    }

    /** 이만큼 받을 때까지 기다린 뒤, 더 오지 않는지도 본다 */
    private void expect(String... want) throws InterruptedException {
        long until = System.nanoTime() + 5_000_000_000L;
        synchronized (got) {
            while (got.size() < want.length && System.nanoTime() < until) got.wait(50);
        }
        Thread.sleep(3 * GAP);
        synchronized (got) { assertEquals(List.of(want), new ArrayList<>(got)); }
    }

    private void answer() {
        synchronized (got) { imes.get(imes.size() - 1).answer(); }
    }

    private void press(int key) { order.input(T_KEY, key, 1); }
    private void release(int key) { order.input(T_KEY, key, 0); }

    @Test void 글자가_없으면_부른_스레드에서_바로_보내고_입력기를_부르지_않는다() {
        press(A); release(A); order.input(T_MOVE, 1, 2); order.input(T_BUTTON, LEFT, 1); order.input(T_BUTTON, LEFT, 0); order.input(T_AXIS, 120, 0);
        assertEquals(List.of("30↓", "30↑", "→1,2", "버튼↓", "버튼↑", "휠120,0"), got);
        assertTrue(imes.isEmpty());
    }

    @Test void 완성된_글자_뒤의_누름은_답을_받고서야_간다() throws Exception {
        order.text('C', "가"); press(SPACE); release(SPACE);
        expect("C가");
        answer();
        expect("C가", "57↓", "?", "57↑");
    }

    @Test void 누름_뒤의_글자는_답과_틈을_기다린다() throws Exception {
        order.text('C', "가");
        expect("C가");
        answer();
        press(SPACE); order.text('P', "ㄴ");
        expect("C가", "57↓", "?");
        long asked = System.nanoTime();
        answer();
        synchronized (got) { while (got.size() < 4) got.wait(5000); }
        assertTrue(System.nanoTime() - asked >= GAP * 1_000_000L, "프로그램이 키를 처리할 틈");
        expect("C가", "57↓", "?", "Pㄴ");
    }

    @Test void 글자를_오래_넣지_않았으면_다음_글자가_왔을_때_묻는다() throws Exception {
        press(A); release(A); order.text('P', "ㄱ");
        expect("30↓", "30↑", "?");
        answer();
        expect("30↓", "30↑", "?", "Pㄱ");
    }

    @Test void 이미_눌린_키의_뗌은_기다리는_글자를_앞지른다() throws Exception {
        press(SPACE); order.text('P', "ㄱ");
        expect("57↓", "?");
        release(SPACE);   // 막히면 프로그램이 스페이스를 되풀이한다
        expect("57↓", "?", "57↑");
    }

    @Test void 줄에_있는_누름의_뗌은_그_뒤의_글자를_기다리지_않는다() throws Exception {
        order.text('C', "가"); press(SPACE); press(A); order.text('P', "ㄴ"); order.text('C', "나"); release(SPACE); release(A);
        expect("C가");
        answer();
        expect("C가", "57↓", "?", "30↓", "?", "57↑", "30↑");
        answer(); answer();
        expect("C가", "57↓", "?", "30↓", "?", "57↑", "30↑", "Pㄴ", "C나");
    }

    @Test void 같은_키가_줄에_있으면_뗌은_앞지르지_않는다() throws Exception {
        press(SPACE); order.text('C', "가");
        expect("57↓", "?");
        release(SPACE); press(SPACE); release(SPACE); press(SPACE); release(SPACE);
        expect("57↓", "?", "57↑");
        answer();
        expect("57↓", "?", "57↑", "C가");
        answer();
        expect("57↓", "?", "57↑", "C가", "57↓", "?", "57↑", "57↓", "?", "57↑");
    }

    @Test void 수식키의_뗌은_줄에_있는_키를_앞지르지_않는다() throws Exception {
        press(CTRL); order.text('C', "가"); press(C); release(C); release(CTRL);
        expect("29↓", "C가");
        answer();
        expect("29↓", "C가", "46↓", "?", "46↑", "29↑");
        got.clear();
        answer();
        press(SHIFT); order.text('C', "나"); press(A); release(SHIFT); release(A);
        expect("42↓", "C나");
        answer();
        expect("42↓", "C나", "30↓", "?", "42↑", "30↑");
    }

    @Test void 수식키는_글을_바꾸지_않아_묻지_않는다() throws Exception {
        press(SHIFT); order.text('P', "ㄲ"); release(SHIFT);
        expect("42↓", "Pㄲ", "42↑");
    }

    @Test void 조합하던_글자를_지우면_뒤의_키가_기다린다() throws Exception {
        order.text('P', "ㄱ"); order.text('P', ""); press(14);
        expect("Pㄱ", "P", "?");
        answer();
        expect("Pㄱ", "P", "?", "14↓", "?");
    }

    @Test void 움직임은_글자를_기다리지_않고_누름은_누른_자리로_간다() throws Exception {
        order.text('C', "가");
        expect("C가");
        order.input(T_MOVE, 1, 1);
        order.input(T_BUTTON, LEFT, 1);
        order.input(T_MOVE, 2, 2); order.input(T_MOVE, 3, 3);
        order.input(T_BUTTON, LEFT, 0);
        order.input(T_MOVE, 4, 4);
        expect("C가", "→1,1");
        answer();
        expect("C가", "→1,1", "버튼↓", "?", "→3,3", "버튼↑", "→4,4");
    }

    @Test void 이미_누른_버튼의_끌기와_뗌은_글자를_기다리지_않는다() throws Exception {
        order.input(T_BUTTON, LEFT, 1); order.text('C', "가");
        expect("버튼↓", "?");
        order.input(T_MOVE, 5, 5); order.input(T_BUTTON, LEFT, 0);
        expect("버튼↓", "?", "→5,5", "버튼↑");
    }

    @Test void 휠은_글자를_기다리지_않지만_Ctrl_은_앞지르지_않고_쏟아지지_않는다() throws Exception {
        order.text('C', "가");
        expect("C가");
        order.input(T_AXIS, 120, 0); order.input(T_AXIS, 120, 0);
        expect("C가", "휠120,0", "휠120,0");
        press(CTRL);
        for (int i = 0; i < 100; i++) order.input(T_AXIS, 30, -2);
        release(CTRL);
        answer();
        expect("C가", "휠120,0", "휠120,0", "29↓", "휠360,-200", "29↑");
    }

    @Test void 폰_화면의_손가락도_같은_규칙이다() throws Exception {
        order.text('C', "가"); order.input(T_PHONE_DOWN, 1, 1); order.input(T_PHONE_MOVE, 2, 2); order.input(T_PHONE_UP, 2, 2);
        expect("C가");
        answer();
        expect("C가", "손↓1,1", "?", "손→2,2", "손↑2,2");
    }

    @Test void 답이_없으면_한도만큼_한_번만_기다리고_친_것을_버리지_않는다() throws Exception {
        order = order(300);
        long began = System.nanoTime();
        order.text('C', "가"); press(SPACE); release(SPACE); order.text('P', "ㄴ"); order.text('C', "나"); press(ENTER); release(ENTER);
        synchronized (got) { while (got.size() < 7) got.wait(5000); }
        long took = (System.nanoTime() - began) / 1_000_000;
        assertTrue(took >= 300 && took < 900, "한 번만 기다린다: " + took + "ms");
        expect("C가", "57↓", "57↑", "Pㄴ", "C나", "28↓", "28↑");
        answer(); answer();   // 다시 답한다: 그 뒤로는 다시 차례를 지킨다
        Thread.sleep(3 * GAP);
        got.clear();
        order.text('C', "다"); press(SPACE);
        expect("C다");
        answer();
        expect("C다", "57↓", "?");
    }

    @Test void 멎은_입력기에는_한도까지만_쓴다() throws Exception {
        order = order(50);
        for (int i = 0; i < 500; i++) order.text('C', "가");
        press(A);
        synchronized (got) { while (!got.contains("30↓")) got.wait(5000); }
        assertTrue(got.stream().filter("C가"::equals).count() <= InputOrder.UNREAD + 1, "소켓이 차면 키보드도 막힌다");
    }

    @Test void 멎은_입력기에_영문만_이어_쳐도_키보드가_막히지_않고_차례도_남는다() throws Exception {
        order.text('C', "가");
        expect("C가");
        answer();
        expect("C가");
        imes.get(0).room = 277;   // 리뷰에서 진짜 소켓이 찬 수
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(5), () -> { for (int i = 0; i < 400; i++) { press(A); release(A); } });
        assertEquals(400, got.stream().filter("30↓"::equals).count());
        assertEquals(InputOrder.UNREAD, got.stream().filter("?"::equals).count());
        got.clear();
        order.text('P', "ㄴ");
        for (int i = 0; i < InputOrder.UNREAD; i++) answer();
        expect("?");   // 묻지 못한 누름을 다시 묻는다
        answer();
        expect("?", "Pㄴ");
    }

    @Test void 입력기가_죽으면_바로_놓고_새것에_다시_붙는다() throws Exception {
        order.text('C', "가"); press(SPACE);
        expect("C가");
        imes.get(0).die();
        expect("C가", "57↓");
        order.text('C', "나");
        expect("C가", "57↓", "?");
        assertEquals(2, imes.size());
        answer();
        expect("C가", "57↓", "?", "C나");
    }

    @Test void 입력기가_없어도_키는_간다() throws Exception {
        refuse = true;
        order.text('C', "가"); press(SPACE); release(SPACE);
        expect("57↓", "57↑");
    }

    @Test void 비우면_밀린_것을_버리고_눌린_것을_모두_뗀다() throws Exception {
        press(CTRL); order.input(T_BUTTON, LEFT, 1); order.input(T_PHONE_DOWN, 7, 8); order.text('C', "가"); press(C); release(C);
        expect("29↓", "버튼↓", "손↓7,8", "?");
        order.reset();
        expect("29↓", "버튼↓", "손↓7,8", "?", "29↑", "버튼↑", "손↑7,8");
        release(CTRL); order.input(T_BUTTON, LEFT, 0); order.input(T_PHONE_UP, 7, 8);   // 늦게 온 뗌은 두 번 보내지 않는다
        expect("29↓", "버튼↓", "손↓7,8", "?", "29↑", "버튼↑", "손↑7,8");
    }

    /** 초점을 잃으면 앱은 조합하던 글자를 확정하고 눌린 키를 모두 뗀다 (DesktopApp.releaseInput) */
    @Test void 초점을_잃었다_바로_돌아와_쳐도_차례가_그대로고_눌린_것이_남지_않는다() throws Exception {
        press(SHIFT); press(A); order.text('C', "가"); press(C);
        expect("42↓", "30↓", "?");
        release(SHIFT); release(A); release(C);          // 초점을 잃음
        press(SHIFT); press(A); release(A); release(SHIFT);   // 돌아와 침
        expect("42↓", "30↓", "?", "30↑");
        answer();
        expect("42↓", "30↓", "?", "30↑", "C가");
        answer();
        expect("42↓", "30↓", "?", "30↑", "C가", "46↓", "?", "42↑", "46↑", "42↓", "30↓", "?", "30↑", "42↑");
        nothingHeld();
    }

    @Test void 입력기가_답하지_않는_중에_초점을_잃어도_뗌은_간다() throws Exception {
        order = order(300);
        press(CTRL); order.text('C', "가"); press(C);
        expect("29↓", "C가");
        release(C); release(CTRL);
        expect("29↓", "C가");
        synchronized (got) { while (got.size() < 5) got.wait(5000); }
        expect("29↓", "C가", "46↓", "46↑", "29↑");
        nothingHeld();
    }

    /** 누름마다 뗌이 뒤따랐다 */
    private void nothingHeld() {
        for (String s : got) {
            if (!s.endsWith("↓")) continue;
            String up = s.replace('↓', '↑');
            assertTrue(got.lastIndexOf(up) > got.lastIndexOf(s), got.stream().collect(Collectors.joining(" ")));
        }
    }

    @Test void 줄이_차면_버리고_눌린_것을_뗀다() throws Exception {
        press(CTRL); order.text('C', "가");
        expect("29↓", "C가");
        for (int i = 0; i < InputOrder.LIMIT; i++) order.input(T_KEY, A, i % 2 == 0 ? 1 : 0);
        expect("29↓", "C가");
        press(ENTER);
        expect("29↓", "C가", "29↑");
        answer();
        expect("29↓", "C가", "29↑", "28↓", "?");
    }
}
