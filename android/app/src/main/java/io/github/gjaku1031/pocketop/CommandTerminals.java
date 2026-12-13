package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.terminal.TerminalBackend;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 폰 터미널에서 도는 확장의 프로그램들 (#40, 규격 3.5 의 terminal). 타일마다 하나다. 화면을 닫아도 프로그램은 살아 있어서 (잘못 누른 뒤로
 * 가기가 ssh 연결을 끊지 않게) 같은 타일을 다시 누르면 이어 보이고, 프로그램이 끝나면 빠진다. 세션이 쥔다: Activity 가 다시 만들어져도 남는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
final class CommandTerminals {
    /** 이 안에 0 이 아닌 코드로 끝나면 뜨지 못한 것이다: 파이썬과 프로그램이 뜨는 1초 남짓에, 사람이 무엇을 하기에는 짧은 틈을 더한 값 */
    static final long START_MS = 3_000;

    /** 끝난 것을 듣는 쪽. failed 는 뜨자마자 실패했다는 뜻이다 */
    interface Ended { void ended(String key, boolean failed); }

    private final LongSupplier clock;
    private final Map<String, TerminalBackend> live = new LinkedHashMap<>();
    private Ended ended = (key, failed) -> { };
    private Consumer<String> copy = text -> { };

    /** @param clock 흐른 시각 (ms) */
    CommandTerminals(LongSupplier clock) { this.clock = clock; }

    /** 붙은 화면이 듣는다. 화면이 떠나면 {@code (key, failed) -> {}} 로 되돌린다 */
    void listen(Ended ended, Consumer<String> copy) {
        this.ended = ended;
        this.copy = copy;
    }

    /** 그 타일의 터미널: 살아 있으면 그것, 아니면 새로 만들어 띄운다 */
    TerminalBackend open(String key, Supplier<TerminalBackend> make) {
        TerminalBackend now = live.get(key);
        if (now != null) return now;
        TerminalBackend b = make.get();
        live.put(key, b);
        long since = clock.getAsLong();
        b.setListener(new TerminalBackend.Listener() {
            @Override public void onSessionEnded() { onSessionEnded(0); }
            @Override public void onSessionEnded(int code) {
                if (!live.remove(key, b)) return;   // 우리가 내렸다
                b.finish();
                ended.ended(key, code != 0 && clock.getAsLong() - since < START_MS);
            }
            @Override public void onCopyRequested(String text) { copy.accept(text); }
        });
        b.start();
        return b;
    }

    /** 지금 도는 타일들 */
    Set<String> running() { return Set.copyOf(live.keySet()); }

    /** 살아 있는 것 모두에 (글자 크기, 글꼴) */
    void each(Consumer<TerminalBackend> f) { live.values().forEach(f); }

    /** 그 확장의 것을 내린다 (지우거나 올릴 때). ext 가 null 이면 모두 (우분투를 갈아 끼울 때) */
    void stop(String ext) {
        for (String key : Set.copyOf(live.keySet())) {
            if (ext != null && !key.startsWith(ext + "/")) continue;
            live.remove(key).finish();
            ended.ended(key, false);
        }
    }
}
