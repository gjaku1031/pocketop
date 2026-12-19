package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.guest.MarkedProcesses;
import android.util.Log;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * 사람이 누르거나 값을 바꾸면 도는 확장의 프로그램을 띄우고 내린다 (규격 3.5·3.6·3.8, ADR-0050). 저절로 도는 것은 {@link Services} 다.
 * 폰 터미널과 모니터에 보이는 일은 화면 쪽이 한다: 여기는 무엇을 어떤 환경으로 띄우고 언제 안 띄우나만 안다.
 * <p>
 * 깔거나 올리거나 지우는 동안, 우분투를 통째로 다루는 동안에는 띄우지 않는다 ({@link Services#ready}). 돌던 것은 {@link Services#hold} 가 함께 내린다.
 * 상태는 일하는 스레드 하나만 만진다 ({@link Port#post}). 끝난 소식도 거기서 준다: 화면의 일은 메인으로 넘긴다.
 * 폰의 것은 {@link Port} 뒤에 있어 안드로이드 없이 돈다 (단위 시험).
 */
public final class Actions {
    private static final String TAG = "PocketopExtRun";
    /** 이 안에 0 이 아닌 코드로 끝나면 뜨지 못한 것이다 (규격 3.5 의 '뜨자마자'): 파이썬과 프로그램이 뜨는 1초 남짓에, 사람이 무엇을 하기에는 짧은 틈을 더한 값 */
    public static final long START_MS = 3_000;
    /** 설정의 apply 가 끝나야 하는 시간 (규격 3.8) */
    static final long APPLY_MS = 30_000;
    /** 모니터에 컴포지터가 뜨기를 기다리는 상한과 그동안 다시 보는 간격. 모니터가 있으면 1초 안에 뜬다 */
    static final long SCREEN_MS = 10_000, LOOK_MS = 200;
    /** 프로그램의 끝 코드 대신 주는 것: 띄우지 못했다, 확장을 내려 두었거나 도는 사이에 내렸다 ({@link Services#hold}) */
    static final int NEVER = -1, HELD = -2;

    /** 프로그램이 창을 열 곳 */
    enum Screen { NONE, /** 떠 있는 데스크탑 */ DESKTOP, /** 데스크탑 없이 모니터 전체 */ MONITOR }

    /** 폰의 것 (운영은 {@link AndroidActionsPort}, 시험은 가짜) */
    interface Port extends MarkedProcesses.Phone {
        /** 그 확장의 명령을 띄워도 되는 차례. 띄울 수 없으면 0 ({@link Services#turn}) */
        long turn(String ext);
        boolean desktopUp();
        /** 모니터의 컴포지터가 받는다 */
        boolean monitorUp();
        /** 띄운다. 끝나면 ended 에 끝 코드를 준다 (아무 스레드에서) */
        void start(ExtensionRun run, Screen screen, Map<String, String> more, IntConsumer ended) throws IOException;
        /** 입출력을 폰 터미널에 이을 명령과 환경. 아직 띄우지 않는다 */
        ProcessBuilder terminal(ExtensionRun run) throws IOException;
        long now();
        /** 일하는 스레드에서, delay 뒤에 (0 이면 온 차례대로) */
        void post(long delay, Runnable r);
    }

    private final Port port;
    /** 컴포지터를 기다리는 모니터 앱과 그것을 띄워 달라고 한 쪽. 기다리는 사이에 내리면 띄우지 않는다 */
    private final Map<ExtensionRun, IntConsumer> waiting = new HashMap<>();

    Actions(Port port) { this.port = port; }

    /**
     * 화면 없이 띄운다: 타일·위젯의 guest, monitor 대신 도는 desktop, 설정의 단추. 데스크탑이 떠 있으면 거기에 창을 열 수 있다. 끝나기를 기다리지 않는다
     *
     * @param failed 띄우지 못했거나 뜨자마자 실패했다
     */
    public void press(ExtensionRun run, Runnable failed) {
        port.post(0, () -> {
            long since = port.now();
            start(run, port.desktopUp() ? Screen.DESKTOP : Screen.NONE, Map.of(), code -> { if (code != 0 && port.now() - since < START_MS) failed.run(); });
        });
    }

    /** 모니터를 채우는 프로그램으로 띄운다. 모니터의 컴포지터가 뜨기를 기다린다. 끝나면 ended */
    public void monitor(ExtensionRun run, IntConsumer ended) {
        port.post(0, () -> {
            waiting.put(run, ended);
            monitor(run, port.now() + SCREEN_MS, ended);
        });
    }

    private void monitor(ExtensionRun run, long until, IntConsumer ended) {
        if (waiting.get(run) != ended) return;   // 그새 내렸다: 내린 쪽은 끝난 소식을 기다리지 않는다
        boolean missing = port.turn(run.ext()) != 0 && !port.monitorUp();
        if (missing && port.now() < until) {
            port.post(LOOK_MS, () -> monitor(run, until, ended));
            return;
        }
        waiting.remove(run);
        if (missing) {
            Log.w(TAG, run.mark() + ": 모니터의 컴포지터가 없어 띄우지 않음");
            ended.accept(NEVER);
        } else {
            start(run, Screen.MONITOR, Map.of(), ended);
        }
    }

    /**
     * 폰 터미널에 이을 명령.
     *
     * @param held 지은 뒤에 그 확장을 내렸나. 띄우는 쪽이 띄운 바로 뒤에 묻고, 그렇다면 닫는다: 내리는 쪽이 훑을 때는 아직 없었다
     */
    public record Terminal(ProcessBuilder command, BooleanSupplier held) { }

    /** 지금 띄울 수 없으면 null 을 준다 */
    public void terminal(ExtensionRun run, Consumer<Terminal> then) {
        port.post(0, () -> {
            Terminal t = null;
            long turn = port.turn(run.ext());
            try {
                if (turn != 0) t = new Terminal(port.terminal(run), () -> port.turn(run.ext()) != turn);
            } catch (IOException e) {
                Log.w(TAG, "명령을 짓지 못함: " + run.mark(), e);
            }
            then.accept(t);
        });
    }

    /** 띄운 것과 그것이 낳은 것을 내린다 */
    public void stop(ExtensionRun run) {
        port.post(0, () -> {
            waiting.remove(run);
            end(run);
        });
    }

    /** 다 내려갈 때까지 이 스레드에서 기다린다: 그 사이에 같은 것을 새로 띄우면 그것까지 내린다 */
    private void end(ExtensionRun run) { MarkedProcesses.end(port, run.mark()::equals); }

    private void start(ExtensionRun run, Screen screen, Map<String, String> more, IntConsumer ended) {
        long turn = port.turn(run.ext());
        // 내린 프로그램의 끝 코드는 그 프로그램의 것이 아니다 (TERM 을 받고 0 으로 끝나는 것도 있다)
        IntConsumer told = code -> {
            int end = code != NEVER && port.turn(run.ext()) != turn ? HELD : code;
            port.post(0, () -> ended.accept(end));
        };
        if (turn == 0) {
            Log.i(TAG, "지금은 띄우지 않음: " + run.mark());
            told.accept(HELD);
            return;
        }
        try {
            port.start(run, screen, more, told);
            Log.i(TAG, "띄움: " + run.mark());
            if (port.turn(run.ext()) != turn) end(run);   // 띄우는 사이에 확장을 올리거나 지우기 시작했다: 그쪽이 내릴 때는 아직 없었다
        } catch (IOException e) {
            Log.w(TAG, "띄우지 못함: " + run.mark(), e);
            told.accept(NEVER);
        }
    }

    // ================= 설정값 (규격 3.8) =================
    /** 바뀐 값을 준다. 끝나면 끝 코드나 {@link #NEVER}, {@link #HELD}. 30초를 넘기면 내린다. 겹치지 않게 부르는 것은 {@link ExtensionSettings} 의 몫이다 */
    void apply(ExtensionRun run, String value, IntConsumer ended) {
        boolean[] done = {false};
        port.post(0, () -> start(run, port.desktopUp() ? Screen.DESKTOP : Screen.NONE, Map.of("POCKETOP_VALUE", value), code -> {
            done[0] = true;
            Log.i(TAG, "끝남: " + run.mark() + " 코드 " + code);
            ended.accept(code);
        }));
        port.post(APPLY_MS, () -> {
            if (done[0]) return;
            Log.w(TAG, run.mark() + " 이(가) " + APPLY_MS / 1000 + "초 안에 끝나지 않아 내림");
            end(run);
        });
    }
}
