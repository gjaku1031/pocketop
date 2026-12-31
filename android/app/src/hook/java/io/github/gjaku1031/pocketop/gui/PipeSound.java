package io.github.gjaku1031.pocketop.gui;

import android.content.Context;
import android.system.Os;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** 지금 판의 소리: 게스트 PulseAudio 의 module-pipe-sink 가 쓰는 파이프(48kHz float32le 스테레오)를 읽어 낸다 (ADR-0007) */
final class PipeSound extends AudioOut {
    private final File fifo;
    private volatile boolean running;

    /**
     * 아직 읽지 않는다. {@link #start} 부터.
     *
     * @param ctx    아무 Context
     * @param fifo   게스트 pulseaudio 가 쓰는 fifo
     * @param target 출력 선택 ({@link AudioOut#AUTO} 또는 {@link AudioOut#key} 의 값), null 이면 자동
     */
    PipeSound(Context ctx, File fifo, String target) {
        super(ctx, target);
        this.fifo = fifo;
    }

    /** 재생 스레드를 띄운다 (fifo 를 읽어 재생). 이미 돌면 그대로 */
    void start() {
        if (running) return;
        running = true;
        new Thread(this::loop, "pocketop-audio").start();
    }

    private void loop() {
        open(50, 0);
        byte[] buf = new byte[RATE * FRAME / 100];   // 10ms
        float[] out = new float[buf.length / 4];
        FloatBuffer floats = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        while (running) {
            for (int i = 0; i < 100 && !fifo.exists(); i++) {
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            }
            try (InputStream in = new FileInputStream(fifo)) {
                // 파이프 버퍼를 줄여 지연을 낮춘다 (기본 64KB = 170ms). 16KB = 약 40ms
                try { Os.fcntlInt(((FileInputStream) in).getFD(), 1031 /* F_SETPIPE_SZ */, 16384); } catch (Exception ignored) { }
                Log.i(TAG, "파이프 연결");
                int have = 0, n;
                while (running && (n = in.read(buf, have, buf.length - have)) > 0) {
                    have += n;
                    int whole = have - have % FRAME;
                    if (whole == 0) continue;
                    floats.rewind();
                    floats.get(out, 0, whole / 4);
                    write(out, whole / 4);
                    // 프레임을 다 못 채운 나머지는 앞으로 당겨 다음 읽기에 잇는다 (채널이 뒤바뀌지 않게)
                    have -= whole;
                    if (have > 0) System.arraycopy(buf, whole, buf, 0, have);
                }
            } catch (Exception e) {
                Log.w(TAG, "파이프: " + e);
            }
            try { Thread.sleep(500); } catch (InterruptedException e) { return; }
        }
    }
}
