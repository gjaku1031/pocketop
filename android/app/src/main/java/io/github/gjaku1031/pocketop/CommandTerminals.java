package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.Actions;
import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 폰 터미널에서 도는 확장의 프로그램들 (#40, 규격 3.5 의 terminal). 타일이나 위젯마다 하나다. 화면을 닫아도 프로그램은 살아 있어서 (잘못 누른 뒤로
 * 가기가 ssh 연결을 끊지 않게) 같은 타일을 다시 누르면 이어 보이고, 프로그램이 끝나면 빠진다. 세션이 쥔다: Activity 가 다시 만들어져도 남는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
final class CommandTerminals {
    /** 끝난 것을 듣는 쪽. failed 는 뜨자마자 실패했다는 뜻이다 ({@link Actions#START_MS}) */
    interface Ended { void ended(ExtensionRun run, boolean failed); }

    private final LongSupplier clock;
    private final Map<ExtensionRun, TerminalBackend> live = new LinkedHashMap<>();
    private Ended ended = (run, failed) -> { };
    private Consumer<String> copy = text -> { };

    /** @param clock 흐른 시각 (ms) */
    CommandTerminals(LongSupplier clock) { this.clock = clock; }

    /** 붙은 화면이 듣는다 */
    void listen(Ended ended, Consumer<String> copy) {
        this.ended = ended;
        this.copy = copy;
    }

    /** 그 화면이 떠난다 (그새 다른 화면이 듣고 있으면 그대로) */
    void unlisten(Ended ended) { if (this.ended == ended) listen((run, failed) -> { }, text -> { }); }

    /** 그 프로그램의 터미널: 살아 있으면 그것, 아니면 새로 만들어 띄운다 */
    TerminalBackend open(ExtensionRun run, Supplier<TerminalBackend> make) {
        TerminalBackend now = live.get(run);
        if (now != null) return now;
        TerminalBackend b = make.get();
        live.put(run, b);
        long since = clock.getAsLong();
        b.setListener(new TerminalBackend.Listener() {
            @Override public void onSessionEnded() { onSessionEnded(0); }
            @Override public void onSessionEnded(int code) {
                if (!live.remove(run, b)) return;   // 우리가 내렸다
                b.finish();
                ended.ended(run, code != 0 && clock.getAsLong() - since < Actions.START_MS);
            }
            @Override public void onCopyRequested(String text) { copy.accept(text); }
        });
        b.start();
        return b;
    }

    /** 지금 도는 것들 */
    Set<ExtensionRun> running() { return Set.copyOf(live.keySet()); }

    /** 살아 있는 것 모두에 (글자 크기, 글꼴) */
    void each(Consumer<TerminalBackend> f) { live.values().forEach(f); }

    /** 내린다. 확장을 지우거나 올릴 때 도는 것은 {@code Services.hold} 가 프로세스째 끝내므로 저절로 빠진다: 이것은 그 앞뒤로 늦게 뜬 것의 몫이다 */
    void stop(ExtensionRun run) {
        TerminalBackend b = live.remove(run);
        if (b == null) return;
        b.finish();
        ended.ended(run, false);
    }

    /** 모두 내린다 (우분투를 갈아 끼울 때) */
    void stopAll() { Set.copyOf(live.keySet()).forEach(this::stop); }
}
