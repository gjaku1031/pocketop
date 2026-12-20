package io.github.gjaku1031.pocketop.shellinput;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Locale;

/**
 * 입력을 셸에서 읽는 길(ADR-0037)의 앱 쪽 수와 걸린 시간: 키가 빠지는지·마우스가 늦는지를 단계마다 견주려고 센다.
 * 사건 하나는 상주가 읽고({@link InputRelay}) → 연결이 받고({@link InputLink}) → 메인 스레드가 풀어({@link InputClient})
 * 키보드·마우스 풀이({@link ShellKeyboard}·{@link ShellMouse})가 낸다. 단계마다의 수가 같아야 하고, 다르면 그 사이에서 빠진 것이다.
 * <p>
 * <b>세는 것은 수와 시간뿐이다.</b> 어느 키인지는 적지 않는다. 그래도 키의 수는 친 글의 길이라 평소 로그에는 남기지 않고,
 * 디버그 명령({@code debug shellinput stats})의 답으로만 낸다 ({@code RouteTally} 와 같은 까닭). 메인 스레드 전용.
 */
@NotShown("디버그 인텐트의 답")
public final class InputTally {
    /** 상주가 답하는 누적 수의 이름 ({@link InputWire#COUNTS} 의 차례) */
    private static final String[] RELAY_NAMES = {"키 누름", "키 뗌", "이동·휠", "묶음 끝", "보내지 못함", "커널이 버림", "독점 안 한 장치의 키 사건", "단축키"};

    /** 걸린 시간의 분포: 2배씩 커지는 칸에 센다 (칸 i 는 2^(i-1)µs 이상 2^i µs 미만). 하나하나를 적어 두지 않는다 */
    static final class Spans {
        private final long[] bins = new long[26];
        private long count, maxNs;

        void add(long ns) {
            long us = Math.max(0, ns) / 1_000;
            bins[Math.min(bins.length - 1, 64 - Long.numberOfLeadingZeros(us))]++;
            count++;
            maxNs = Math.max(maxNs, ns);
        }

        long count() { return count; }

        /** 그 몫(0~1)이 들어가는 칸의 윗값 (ms). 센 것이 없으면 0 */
        double atMost(double share) {
            long need = (long) Math.ceil(count * share), seen = 0;
            for (int i = 0; i < bins.length; i++) {
                seen += bins[i];
                if (seen >= need && seen > 0) return (1L << i) / 1_000.0;
            }
            return 0;
        }

        String text() {
            if (count == 0) return "없음";
            return String.format(Locale.US, "%d번 중앙 ≤%.3f · p99 ≤%.3f · 최대 %.3f ms", count, atMost(0.5), atMost(0.99), maxNs / 1e6);
        }

        void reset() {
            java.util.Arrays.fill(bins, 0);
            count = 0;
            maxNs = 0;
        }
    }

    /** 연결이 받은 사건: 상주가 세는 것과 같은 갈래 (키·버튼 누름, 뗌, 이동·휠, 묶음 끝) */
    int rxKeyDown, rxKeyUp, rxRel, rxSyn;
    /** 놓으라고 한 뒤나 모르는 장치에서 늦게 와 버린 사건 */
    int late;
    /** 키보드 풀이가 낸 것: 누름·뗌·만든 반복·억지로 뗀 것(진짜 뗌 없이), 버린 것(커널 반복, 누른 적 없는 키의 뗌) */
    int keyDown, keyUp, keyRepeat, keyLifted, keyDropped;
    /** 마우스 풀이가 낸 것: 이동(하나로 모은 것)과 거기 묶인 보고 수, 버튼이 바뀐 수, 휠, 받는 쪽이 받지 않은 것(마우스 잡기 꺼짐) */
    int moves, moveSamples, buttons, wheels, mouseDropped;
    /** 안드로이드로 갈 키: 폰이 한 것(볼륨)과 넘길 길이 없어 버린 것(전원·홈 등) */
    int toPhone, noRoute;
    /** 걸린 시간: 상주가 읽음 → 연결이 받음 → 메인 스레드가 풂. 키와 이동 따로 */
    final Spans keyToLink = new Spans(), keyToMain = new Spans(), moveToLink = new Spans(), moveToMain = new Spans();
    /** 상주가 마지막으로 답한 누적 수와, 지운 때의 값 (상주는 지우지 않으므로 앱이 뺀다). 답이 없었으면 null */
    private int[] relay, relayBase = new int[InputWire.COUNT_FIELDS];

    void relay(int[] counts) { relay = counts.clone(); }

    /** 지금부터 다시 센다 */
    public void reset() {
        rxKeyDown = rxKeyUp = rxRel = rxSyn = late = 0;
        keyDown = keyUp = keyRepeat = keyLifted = keyDropped = 0;
        moves = moveSamples = buttons = wheels = mouseDropped = 0;
        toPhone = noRoute = 0;
        keyToLink.reset();
        keyToMain.reset();
        moveToLink.reset();
        moveToMain.reset();
        if (relay != null) relayBase = relay.clone();
    }

    /**
     * 디버그 {@code input} 의 답 한 줄을 만든다: 상주가 보낸 수와 앱이 받은 수를 갈래마다 견주고, 걸린 시간을 붙인다. 어느 키인지는 넣지 않는다.
     *
     * @return 답 한 줄 (상주의 답이 아직 없으면 그렇다고 적는다)
     */
    public String text() {
        StringBuilder b = new StringBuilder();
        b.append("상주가 보냄 ");
        if (relay == null) b.append("모름 (답이 아직 없음)");
        else for (int i = 0; i < InputWire.COUNT_FIELDS; i++) b.append(i > 0 ? " · " : "").append(RELAY_NAMES[i]).append(' ').append(relay[i] - relayBase[i]);
        b.append(" | 연결이 받음 키 누름 ").append(rxKeyDown).append(" · 키 뗌 ").append(rxKeyUp).append(" · 이동·휠 ").append(rxRel)
                .append(" · 묶음 끝 ").append(rxSyn).append(" · 늦게 와 버림 ").append(late);
        b.append(" | 키보드가 냄 누름 ").append(keyDown).append(" · 뗌 ").append(keyUp).append(" · 반복 ").append(keyRepeat)
                .append(" · 억지 뗌 ").append(keyLifted).append(" · 버림 ").append(keyDropped);
        b.append(" | 마우스가 냄 이동 ").append(moves).append(" (묶인 보고 ").append(moveSamples).append(") · 버튼 ").append(buttons)
                .append(" · 휠 ").append(wheels).append(" · 받지 않음 ").append(mouseDropped);
        b.append(" | 폰으로 ").append(toPhone).append(" · 길 없음 ").append(noRoute);
        b.append(" | 키 상주→연결 ").append(keyToLink.text()).append(", 연결→메인 ").append(keyToMain.text());
        b.append(" | 이동 상주→연결 ").append(moveToLink.text()).append(", 연결→메인 ").append(moveToMain.text());
        return b.toString();
    }
}
