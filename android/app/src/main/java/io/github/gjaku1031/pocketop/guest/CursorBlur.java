package io.github.gjaku1031.pocketop.guest;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 커서의 모션 블러의 지금과 값 (ADR-0089). 그리는 것은 게스트의 KWin 에 싣는 효과({@code vm/kwin})이고, 켜고 끄는 것은 {@code gui} 가 데스크탑에 넣는다.
 * 여기서는 게스트의 {@code pocketop-cursor-blur} 에 묻기만 한다. 뒷 스레드에서
 */
public final class CursorBlur {
    private static final String COMMAND = "pocketop-cursor-blur";
    private static final int STATUS_SECONDS = 15;

    /** {@link Now} 의 상태 */
    public enum State {
        /** 돌고 있다 */
        ON,
        /** 돌고 있지 않다 */
        OFF,
        /** 우분투의 KWin 이 앱이 담은 효과와 다른 판이라 쉰다 */
        OUTDATED,
        /** 판은 맞는데 KWin 이 싣지 않았다 */
        REFUSED,
        /** 실은 KWin 이 잇달아 죽어 그만 실었다. 껐다가 켜면 다시 해 본다 */
        STOPPED,
        /** 데스크탑이 떠 있지 않다 */
        CLOSED,
        /** 답이 없거나 모르는 답이다 */
        UNKNOWN
    }

    /**
     * 게스트의 답 하나.
     *
     * @param state  상태
     * @param detail {@link State#OUTDATED} 면 우분투의 KWin 의 판, 아니면 빈 글
     */
    public record Now(State state, String detail) { }

    /**
     * 블러를 켠 장과 끈 장에 KWin 이 쓴 시간. 시간은 마이크로초이고 블러가 그려질 만큼 빠르게 움직인 장만 센다.
     *
     * @param gpuKnown GPU 의 시간을 쟀다 (드라이버가 시각을 적어 주지 않으면 못 잰다)
     * @param on       블러를 그린 장들
     * @param off      그 사이사이 1초씩 블러를 그리지 않은 장들
     */
    public record Cost(boolean gpuKnown, Side on, Side off) { }

    /**
     * {@link Cost} 의 한쪽.
     *
     * @param frames 장의 수
     * @param cpu50  CPU 시간의 가운데 값
     * @param cpu95  CPU 시간의 95번째 백분위
     * @param gpu50  GPU 시간의 가운데 값
     * @param gpu95  GPU 시간의 95번째 백분위
     * @param shown  화면에 나온 간격을 센 장
     * @param late   그 가운데 한 박자 반을 넘겨 나온 장
     */
    public record Side(int frames, int cpu50, int cpu95, int gpu50, int gpu95, int shown, int late) { }

    private CursorBlur() { }

    /**
     * 지금 어떤지 묻는다. 꺼진 우분투를 켜지 않는다.
     *
     * @return 답
     */
    public static Now now() {
        if (!Guest.get().desktopUp()) return new Now(State.CLOSED, "");
        try {
            return parse(ask(STATUS_SECONDS, "status"));
        } catch (IOException e) {
            return new Now(State.UNKNOWN, "");
        }
    }

    /**
     * 블러를 1초마다 번갈아 그리지 않으며 잰다. 그동안 마우스가 빠르게 움직여야 한다. 꺼져 있으면 재는 동안만 켠다.
     *
     * @param seconds 잴 시간 (초, 4 부터 999)
     * @return 잰 값. 잴 수 없으면 null: 까닭은 {@link #now} 가 말한다
     * @throws IOException 우분투에 시키지 못했다
     */
    public static Cost measure(int seconds) throws IOException {
        return Guest.get().desktopUp() ? cost(ask(seconds + STATUS_SECONDS, "measure", String.valueOf(seconds))) : null;
    }

    static Now parse(String line) {
        String[] w = line == null ? new String[] {""} : line.trim().split(" ", 2);
        State s;
        switch (w[0]) {
            case "on": s = State.ON; break;
            case "off": s = State.OFF; break;
            case "outdated": s = State.OUTDATED; break;
            case "refused": s = State.REFUSED; break;
            case "stopped": s = State.STOPPED; break;
            case "closed": s = State.CLOSED; break;
            default: s = State.UNKNOWN; break;
        }
        return new Now(s, s == State.OUTDATED && w.length > 1 ? w[1] : "");
    }

    static Cost cost(String line) {
        if (line == null || !line.startsWith("measured ")) return null;
        Map<String, Integer> v = new HashMap<>();
        for (String word : line.trim().split(" ")) {
            int eq = word.indexOf('=');
            if (eq < 0) continue;
            try {
                v.put(word.substring(0, eq), Integer.valueOf(word.substring(eq + 1)));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new Cost(v.getOrDefault("gpu", 0) == 1, side(v, "on_"), side(v, "off_"));
    }

    private static Side side(Map<String, Integer> v, String at) {
        return new Side(v.getOrDefault(at + "frames", 0), v.getOrDefault(at + "cpu50", 0), v.getOrDefault(at + "cpu95", 0),
                v.getOrDefault(at + "gpu50", 0), v.getOrDefault(at + "gpu95", 0), v.getOrDefault(at + "shown", 0), v.getOrDefault(at + "late", 0));
    }

    private static String ask(int seconds, String... args) throws IOException {
        Guest g = Guest.get();
        Process p = g.start(new GuestCommand(g.script(COMMAND), args).noInput().mergeError());
        try {
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) throw new IOException(COMMAND + " is still running");
            return new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)).readLine();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            p.destroy();
        }
    }
}
