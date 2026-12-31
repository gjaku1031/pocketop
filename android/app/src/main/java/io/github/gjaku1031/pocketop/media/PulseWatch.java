package io.github.gjaku1031.pocketop.media;

import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * 게스트 pulseaudio 의 일을 지켜본다: 게스트 {@code pactl subscribe} 하나를 메인 프로세스에서 띄워 그 출력을 읽고 둘에게 나눈다.
 * <ul>
 * <li>녹음 스트림(source-output)·소스에 일이 생기면 {@link MicDemand#QUERY} 로 다시 세어 마이크에 넘긴다 ({@link MicDemand.Users}).</li>
 * <li>출력(sink)에 일이 생기면 음량 맞춤에 알린다 ({@link GuestVolume#guestChanged}: 읽는 일은 그쪽이 이 스레드에서 한다).</li>
 * </ul>
 * 게스트에 따로 감시 스크립트·소켓을 두지 않는다: pactl 은 데스크탑이 까는 pulseaudio-utils 에 있다. 둘이 하나의 subscribe 를 나눠 쓴다
 * (상주 프로세스를 늘리지 않는다).
 */
final class PulseWatch {
    static final String TAG = "PocketopMic";

    /** 게스트 bash 명령을 띄운다 (진짜는 {@code Guest#soundCommand}: 우분투 + PULSE_SERVER 환경, stderr 는 stdout 에 섞는다) */
    interface Guest { Process run(String bash) throws IOException; }

    /**
     * pulseaudio 가 뜨기 전이거나 다시 뜨면 pactl subscribe 가 바로 끝난다: pulse 는 준비됨을 알리지 않으므로 1초마다 다시 붙는다.
     * 붙을 때마다 {@value #SYNC} 를 먼저 찍어 그때의 상태를 한 번 센다 (붙기 전에 생긴 스트림을 놓치지 않게, 새로 뜬 pulse 의 음량을 다시 읽게).
     * pactl 은 뒤에 띄워 기다리고, TERM 을 받으면(Java 의 {@link Process#destroy}) 그 pactl 도 죽이고 끝난다: bash 만 죽으면 pactl 이
     * 고아로 남아 pulse 에 계속 붙어 있다 (리뷰 지적)
     */
    static final String SYNC = "pocketop-mic-sync";
    static final String SUBSCRIBE = "p=; trap '[ -n \"$p\" ] && kill $p 2>/dev/null; exit 0' TERM INT HUP; "
            + "while :; do if pactl info >/dev/null 2>&1; then echo " + SYNC + "; pactl subscribe & p=$!; wait $p; p=; fi; sleep 1 & wait $!; done";

    /** 감시 프로세스(게스트 bash)째 끝났을 때 다시 띄우기까지 쉬는 시간: 띄우지 못하는 동안 쉬지 않고 되풀이하지 않게 */
    static final long AGAIN_MS = 5_000;

    private final Guest guest;
    private final long againMs;
    private final Consumer<MicDemand.Users> demand;
    private final Consumer<Boolean> sink;
    private volatile boolean running;
    private volatile Process sub;
    /** 앞서도 띄우지 못했다. 우분투가 꺼져 있는 동안 같은 줄을 되풀이하지 않는다. 감시 스레드만 */
    private boolean failing;

    /**
     * @param guest  게스트 bash 를 띄우는 길
     * @param demand 마이크를 쓰는 녹음 스트림을 다시 센 결과를 받는 쪽 (이 감시의 스레드에서 부른다)
     * @param sink   게스트 출력에 일이 생겼다 (이 감시의 스레드에서 부른다). 값이 true 면 막 붙었다: pulseaudio 가 새로 떴을 수 있다
     */
    PulseWatch(Guest guest, Consumer<MicDemand.Users> demand, Consumer<Boolean> sink) { this(guest, demand, sink, AGAIN_MS); }

    /** 시험용: 다시 띄우기까지 쉬는 시간(ms)도 정한다 */
    PulseWatch(Guest guest, Consumer<MicDemand.Users> demand, Consumer<Boolean> sink, long againMs) {
        this.guest = guest;
        this.demand = demand;
        this.sink = sink;
        this.againMs = againMs;
    }

    void start() {
        if (running) return;
        running = true;
        new Thread(this::loop, "pocketop-pulse-watch").start();
    }

    void stop() {
        running = false;
        Process p = sub;
        if (p != null) p.destroy();
    }

    /**
     * 마이크 쪽을 다시 셀 줄인가: 붙음 표시, 녹음 스트림·소스의 생김('new')·사라짐('remove'). 'change' 는 세지 않는다: 녹음 중에는 AGC·음량이
     * 스트림을 끊임없이 바꿔 그때마다 pactl list 를 띄우게 된다 (리뷰 지적). 다른 소스로 옮기는 것도 'change' 라 놓치지만, Chrome 은
     * 장치를 바꿀 때 스트림을 새로 연다
     */
    static boolean relevant(String line) {
        if (line.equals(SYNC)) return true;
        if (!line.startsWith("Event 'new'") && !line.startsWith("Event 'remove'")) return false;
        return line.contains("on source-output #") || line.contains("on source #");
    }

    /**
     * 음량 쪽을 다시 읽을 줄인가: 붙음 표시, 출력(sink)의 생김·바뀜. 프로그램별 스트림(sink-input)의 음량은 보지 않는다:
     * 맞추는 것은 출력 하나의 음량이다. 출력의 'change' 는 소리가 나기 시작·멈출 때도 오지만 드물고, 같은 값이면 맞춤이 아무것도 하지 않는다
     */
    static boolean sinkEvent(String line) {
        if (line.equals(SYNC)) return true;
        return (line.startsWith("Event 'change'") || line.startsWith("Event 'new'")) && line.contains("on sink #");
    }

    /**
     * {@link #stop} 할 때까지 감시 프로세스를 띄워 둔다. pactl 만 끝나면 {@link #SUBSCRIBE} 가 다시 붙지만 bash 가 죽으면(시스템이 자식
     * 프로세스를 정리함, 게스트에서 죽임) 여기서 다시 띄운다: 그대로 두면 데스크탑을 다시 켤 때까지 마이크와 음량 맞춤이 멈춘다
     */
    private void loop() {
        while (running) {
            watchOnce();
            if (!running) return;
            if (!failing) Log.w(TAG, "게스트 pulse 감시가 끝남: " + againMs + "ms 뒤 다시 띄운다");
            try {
                Thread.sleep(againMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** 감시 프로세스 하나를 띄워 끝날 때까지 읽는다. 끝나면 마이크를 쓰는 쪽이 없다고 알린다 */
    private void watchOnce() {
        try {
            Process p = guest.run(SUBSCRIBE);
            sub = p;
            failing = false;
            if (!running) { p.destroy(); return; }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (running && (line = r.readLine()) != null) {
                    String l = line.trim();
                    if (relevant(l)) count();
                    if (sinkEvent(l)) sink.accept(l.equals(SYNC));
                }
            }
        } catch (IOException e) {
            if (running && !failing) Log.w(TAG, "pactl subscribe: " + againMs + "ms 마다 다시 띄운다", e);
            failing = true;
        }
        demand.accept(new MicDemand.Users(0, java.util.Collections.emptyList()));
    }

    private void count() {
        try {
            Process q = guest.run(MicDemand.QUERY);
            String out = readAll(q);
            MicDemand.Users u = MicDemand.users(out);
            Log.i(TAG, "Pocketop 마이크를 쓰는 녹음 스트림 " + u.count + (u.app() != null ? " (" + u.app() + ")" : ""));
            demand.accept(u);
        } catch (IOException e) {
            Log.w(TAG, "pactl list", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 띄운 게스트 명령의 출력을 끝까지 읽고 끝나기를 기다린다.
     *
     * @param q 띄운 게스트 명령
     * @return 표준 출력 (stderr 가 섞였을 수 있다)
     */
    static String readAll(Process q) throws IOException, InterruptedException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        try (InputStream in = q.getInputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        }
        q.waitFor();
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
}
