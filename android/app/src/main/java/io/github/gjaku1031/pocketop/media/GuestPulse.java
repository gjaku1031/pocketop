package io.github.gjaku1031.pocketop.media;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.IOException;
import java.util.function.IntConsumer;

/**
 * 게스트 pulseaudio 에 붙어 있는 동안의 일을 여는 곳: {@link PulseWatch} 하나를 띄워 마이크({@link Mic})와 음량 맞춤({@link GuestVolume})에 나눈다.
 * 메인 프로세스에 하나. 데스크탑 컴포지터(:wayland, 게스트 pulseaudio 를 띄운다)가 붙으면 {@link #start}, 내려가면 {@link #stop}
 * ({@code gui.GuiClient} 가 부른다).
 */
public final class GuestPulse {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static GuestPulse instance;

    /**
     * 프로세스에 하나인 것을 얻는다.
     *
     * @param c 아무 Context
     * @return 프로세스에 하나인 것 (앱 Context 만 쥔다)
     */
    public static synchronized GuestPulse of(Context c) {
        if (instance == null) instance = new GuestPulse(c.getApplicationContext() != null ? c.getApplicationContext() : c);
        return instance;
    }

    private final Context app;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** 지금 붙은 감시 (메인 스레드). 데스크탑이 없으면 null */
    private PulseWatch watch;

    private GuestPulse(Context app) { this.app = app; }

    /**
     * 데스크탑 컴포지터가 붙었다: 게스트 pactl 을 지켜보기 시작한다 (이미 보고 있으면 알리는 길만 바꾼다). 메인 스레드.
     *
     * @param gain 데스크탑 음량을 소리를 내는 쪽(:wayland 의 AudioOut)에 알리는 길 (pulseaudio 날값, 메인 스레드에서 부른다)
     */
    public void start(IntConsumer gain) {
        Mic mic = Mic.of(app);
        GuestVolume volume = GuestVolume.of(app);
        volume.start(GuestPulse::guest, gain);
        if (watch != null) return;
        watch = new PulseWatch(GuestPulse::guest, u -> h.post(() -> mic.demand(u)), volume::guestChanged);
        watch.start();
    }

    /** 데스크탑이 내려갔다: 감시를 멈추고 마이크를 바로 끈다, 음량 맞춤도 멈춘다. 메인 스레드 */
    public void stop() {
        if (watch != null) { watch.stop(); watch = null; }
        GuestVolume.of(app).stop();
        Mic.of(app).stop();
    }

    /** @return 게스트 pactl 을 지켜보는 중인가. 메인 스레드 */
    boolean watching() { return watch != null; }

    /**
     * 게스트 bash 명령 하나 (pulseaudio 소켓을 가리킨 환경). stderr 는 stdout 에 섞는다.
     *
     * @param bash 게스트에서 돌릴 bash 한 줄
     * @return 띄운 프로세스
     */
    static Process guest(String bash) throws IOException {
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", "-c", bash);
        pb.environment().put("XDG_RUNTIME_DIR", "/run/pocketop");
        pb.environment().put("PULSE_SERVER", "unix:/run/pocketop/pulse-native");
        pb.redirectErrorStream(true);
        return pb.start();
    }
}
