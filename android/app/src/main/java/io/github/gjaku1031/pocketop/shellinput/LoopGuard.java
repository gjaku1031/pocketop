package io.github.gjaku1031.pocketop.shellinput;

import java.util.function.BooleanSupplier;

/**
 * 본 고리의 지킴 (ADR-0037 결정 4). 먹통 방지 규칙(멈춘 앱 가리기, 단축키)은 모두 본 고리 안에서 돈다. 그래서 장치를 쥔 채 고리가
 * 서면(장치 목록이나 눌린 키를 읽는 다른 프로그램이 끝나지 않을 때) 규칙도 같이 선다. 무선 디버깅이 꺼져 있으면 밖에서 죽여 줄 것도 없다.
 * <p>
 * 다른 스레드가 고리의 박자를 본다: 쥔 채 {@link #STALL_NS} 넘게 박자가 없으면 프로세스를 끝낸다. 끝나면 커널이 독점을 푼다.
 * 쥔 것이 없을 때 고리는 깨울 일이 올 때까지 잔다: 그때는 박자가 없어도 선 것이 아니다. 안드로이드 클래스를 쓰지 않는다.
 */
final class LoopGuard {
    /**
     * 앱이 말이 없을 때 놓는 시한({@link InputRelay#SILENCE_NS})보다 길게: 그 규칙이 먼저 돌 틈을 준다.
     * 장치 목록 읽기 한 번(2초에 스스로 끊는다)과 눌린 키 읽기 한 번(2초)이 겹쳐도 넘지 않는다
     */
    static final long STALL_NS = 5_000_000_000L;

    private final BooleanSupplier holding;
    private volatile long beat;

    /** @param holding 장치를 쥐고 있는가 (아무 스레드에서 읽을 수 있어야 한다) */
    LoopGuard(BooleanSupplier holding, long now) {
        this.holding = holding;
        beat = now;
    }

    /** 고리가 한 바퀴 돌 때마다 (기다리다 깬 바로 뒤에) */
    void beat(long now) { beat = now; }

    /** 쥔 채 고리가 서 있는가 */
    boolean stalled(long now) { return holding.getAsBoolean() && now - beat > STALL_NS; }
}
