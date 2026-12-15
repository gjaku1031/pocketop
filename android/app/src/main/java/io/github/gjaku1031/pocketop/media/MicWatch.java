package io.github.gjaku1031.pocketop.media;

import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * 게스트가 Pocketop 마이크를 쓰기 시작·그만두는 것을 지켜본다 (#420): 게스트 {@code pactl subscribe} 를 메인 프로세스에서 띄워 그 출력을 읽고,
 * 녹음 스트림(source-output)·소스에 일이 생길 때마다 {@link MicDemand#QUERY} 로 다시 세어 넘긴다 ({@link MicDemand.Users}).
 * 게스트에 따로 감시 스크립트·소켓을 두지 않는다: pactl 은 데스크탑이 까는 pulseaudio-utils 에 있다.
 */
final class MicWatch {
    static final String TAG = "PocketopMic";

    /** 게스트 bash 명령을 띄운다 (진짜는 {@link Mic}: LinuxRuntime + PULSE_SERVER 환경, stderr 는 stdout 에 섞는다) */
    interface Guest { Process run(String bash) throws IOException; }

    /**
     * pulseaudio 가 뜨기 전이거나 다시 뜨면 pactl subscribe 가 바로 끝난다: pulse 는 준비됨을 알리지 않으므로 1초마다 다시 붙는다.
     * 붙을 때마다 {@value #SYNC} 를 먼저 찍어 그때의 상태를 한 번 센다 (붙기 전에 생긴 스트림을 놓치지 않게).
     * pactl 은 뒤에 띄워 기다리고, TERM 을 받으면(Java 의 {@link Process#destroy}) 그 pactl 도 죽이고 끝난다: bash 만 죽으면 pactl 이
     * 고아로 남아 pulse 에 계속 붙어 있다 (리뷰 지적)
     */
    static final String SYNC = "pocketop-mic-sync";
    static final String SUBSCRIBE = "p=; trap '[ -n \"$p\" ] && kill $p 2>/dev/null; exit 0' TERM INT HUP; "
            + "while :; do if pactl info >/dev/null 2>&1; then echo " + SYNC + "; pactl subscribe & p=$!; wait $p; p=; fi; sleep 1 & wait $!; done";

    private final Guest guest;
    private final Consumer<MicDemand.Users> demand;
    private volatile boolean running;
    private volatile Process sub;

    MicWatch(Guest guest, Consumer<MicDemand.Users> demand) { this.guest = guest; this.demand = demand; }

    void start() {
        if (running) return;
        running = true;
        new Thread(this::loop, "pocketop-mic-watch").start();
    }

    void stop() {
        running = false;
        Process p = sub;
        if (p != null) p.destroy();
    }

    /**
     * 다시 셀 줄인가: 붙음 표시, 녹음 스트림·소스의 생김('new')·사라짐('remove'). 'change' 는 세지 않는다: 녹음 중에는 AGC·음량이
     * 스트림을 끊임없이 바꿔 그때마다 pactl list 를 띄우게 된다 (리뷰 지적). 다른 소스로 옮기는 것도 'change' 라 놓치지만, Chrome 은
     * 장치를 바꿀 때 스트림을 새로 연다
     */
    static boolean relevant(String line) {
        if (line.equals(SYNC)) return true;
        if (!line.startsWith("Event 'new'") && !line.startsWith("Event 'remove'")) return false;
        return line.contains("on source-output #") || line.contains("on source #");
    }

    private void loop() {
        try {
            Process p = guest.run(SUBSCRIBE);
            sub = p;
            if (!running) { p.destroy(); return; }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (running && (line = r.readLine()) != null) if (relevant(line.trim())) count();
            }
        } catch (IOException e) {
            if (running) Log.w(TAG, "pactl subscribe", e);
        }
        demand.accept(new MicDemand.Users(0, java.util.Collections.emptyList()));
    }

    private void count() {
        try {
            Process q = guest.run(MicDemand.QUERY);
            String out;
            try (InputStream in = q.getInputStream()) { out = new String(readAll(in), StandardCharsets.UTF_8); }
            q.waitFor();
            MicDemand.Users u = MicDemand.users(out);
            Log.i(TAG, "Pocketop 마이크를 쓰는 녹음 스트림 " + u.count + (u.app() != null ? " (" + u.app() + ")" : ""));
            demand.accept(u);
        } catch (IOException e) {
            Log.w(TAG, "pactl list", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
