package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.guest.VideoDecode;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * 데스크톱 하나가 도는 동안의 영상 해독 (ADR-0085): 이번 데스크톱이 부품을 쓸지 정하고, 쓰면 데몬을 함께 띄워 지키고({@link VideoDecoder}) 함께 끝낸다.
 * 꺼져 있으면 데스크톱의 환경에 아무것도 넣지 않고 아무것도 띄우지 않는다. 데스크톱 스레드에서만 부른다
 */
final class DesktopVideo {
    interface Port {
        /** @return 앱의 files 폴더 */
        File files();
        /** @return 스위치가 켜져 있고 이 폰에서 된다 */
        boolean on();
        /** @return 데몬을 새로 띄운 것 */
        Process start(List<String> command, File log) throws IOException;
        /** 데몬을 바로 죽인다 ({@link VideoDecoder.Port#kill}) */
        void kill();
    }

    private final Port port;
    /** 이번에 띄우는 데스크톱이 부품을 쓴다 */
    private boolean ready;
    private VideoDecoder decoder;

    DesktopVideo(Port port) { this.port = port; }

    /**
     * 데스크톱을 띄우기 직전: 부품을 쓸지 정하고, 쓰지 않는 부품을 치운다.
     *
     * @param env 데스크톱을 띄울 환경
     */
    void beforeDesktop(Map<String, String> env) {
        File root = LinuxRuntime.root();
        boolean on = port.on();
        try {
            VideoDecode.tidy(root, on);
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "쓰지 않는 영상 해독 부품을 지우지 못함", e);
        }
        ready = on && VideoDecode.installed(root);
        if (ready) VideoDecode.environment(env);
    }

    /** @param on 데스크톱이 돌기 시작했으면 true, 끝났으면 false */
    void running(boolean on) {
        if (decoder != null) decoder.stop();
        decoder = null;
        boolean use = on && ready;
        VideoDecode.desktopState(port.files(), use ? VideoDecode.IN_USE : null);
        if (!use) return;
        List<String> command = VideoDecode.command(LinuxRuntime.root());
        File log = new File(port.files(), "gui/video-decode.log");
        decoder = new VideoDecoder(new VideoDecoder.Port() {
            @Override public Process start() throws IOException { return port.start(command, log); }

            @Override public void kill() { port.kill(); }

            @Override public void failing(Integer code) { VideoDecode.desktopState(port.files(), code == null ? VideoDecode.IN_USE : code.toString()); }
        });
        new Thread(decoder, "pocketop-video").start();
        Log.i(DesktopCodes.TAG, "영상 해독 데몬 시작");
    }
}
