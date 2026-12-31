package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.media.VolumeSync;
import io.github.gjaku1031.pocketop.relay.RelayDialer;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * 게스트의 소리를 폰과 모니터에 낸다. 게스트의 {@code pocketop-sound} 에 붙어 소리를 받고(docs/avf/PROTOCOL.md "소리와 마이크") {@link SoundPace} 로
 * 박자를 맞춰 {@link AudioOut} 에 쓴다. 소리를 내는 프로그램이 없으면 게스트가 아무것도 보내지 않으므로 이 스레드는 잔다
 */
final class DesktopSound implements SessionLink.Daemon, AutoCloseable {
    /** 소리를 내는 곳. 모두 받는 스레드에서 부른다 */
    interface Speaker {
        /**
         * 낸다. 자리가 없으면 기다린다.
         *
         * @param samples 왼쪽과 오른쪽이 번갈아. 이 안에서 고쳐도 된다
         * @param n       표본의 수
         */
        void play(float[] samples, int n);

        /** @return 받고 아직 내지 않은 프레임 */
        int pending();

        /**
         * 게스트가 출력의 음량만큼 깎아 보낸다. 다른 스레드에서도 부른다.
         *
         * @param raw 출력의 음량 (pulseaudio 의 날값)
         */
        void volume(int raw);
    }

    /** 이보다 오래 조용했으면 쉬다가 새로 시작한 소리로 친다 (ms). 게스트는 소리가 나는 동안 21ms 마다 보낸다 */
    private static final int REST_MS = 200;
    private static final String GREETING = "run ";

    private final SessionLink link;
    private final Speaker speaker;
    /** 이 연결이 (또는 앞의 것이 끊긴 뒤로) 음량을 들었다. this 를 쥐고 */
    private boolean told;
    // 아래는 받는 스레드만
    private String run;
    private volatile SoundPace pace = new SoundPace();

    /**
     * 아직 붙지 않는다.
     *
     * @param dialer  게스트에 거는 길
     * @param speaker 낼 곳
     */
    DesktopSound(RelayDialer dialer, Speaker speaker) {
        this.speaker = speaker;
        link = new SessionLink(dialer, "pocketop-sound.sock", "pocketop-sound", this);
    }

    /** 데스크탑이 떠 있나 */
    void up(boolean on) { link.up(on); }

    @Override public void talk(InputStream in) throws IOException {
        String hello = SessionLink.line(in);
        if (!hello.startsWith(GREETING)) throw new IOException("not the sound of the desktop");
        greeted(hello);
        pace = new SoundPace();
        byte[] bytes = new byte[SoundPace.MAX * AudioOut.FRAME];
        float[] samples = new float[SoundPace.MAX * 2];
        FloatBuffer floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        long before = 0;
        for (int have = 0, n; (n = in.read(bytes, have, bytes.length - have)) > 0; ) {
            have += n;
            int frames = have / AudioOut.FRAME;
            if (frames == 0) continue;
            floats.rewind();
            floats.get(samples, 0, frames * 2);
            long now = System.nanoTime() / 1_000_000;
            n = pace.take(samples, frames, speaker.pending(), now - before < REST_MS);
            if (n > 0) speaker.play(pace.out, n);
            before = System.nanoTime() / 1_000_000;
            // 프레임을 다 못 채운 나머지는 다음에 잇는다 (채널이 뒤바뀌지 않게)
            have -= frames * AudioOut.FRAME;
            System.arraycopy(bytes, frames * AudioOut.FRAME, bytes, 0, have);
        }
        throw new EOFException("the sound ended");
    }

    /**
     * 게스트의 출력의 음량. 메인이 바뀔 때만 알리므로, 소리에 붙기 전에 온 것도 쓴다.
     *
     * @param raw pulseaudio 의 날값
     */
    synchronized void volume(int raw) {
        told = true;
        speaker.volume(raw);
    }

    /** 소리 서버가 새로 떴으면 앞의 음량은 틀리다: 그것으로 되돌리면 소리가 커진다. 새 음량을 이미 들었으면 그것이 맞다 */
    private synchronized void greeted(String hello) {
        if (!hello.equals(run) && !told) speaker.volume(VolumeSync.NORM);
        run = hello;
    }

    @Override public void lost() {
        synchronized (this) { told = false; }
        Log.i(AudioOut.TAG, "소리의 연결이 끊김: " + pace);
    }

    @Override public void close() { link.close(); }

    /** @return 이 연결에서 맞춘 일 (dumpsys) */
    @Override public String toString() { return "sound " + pace; }
}
