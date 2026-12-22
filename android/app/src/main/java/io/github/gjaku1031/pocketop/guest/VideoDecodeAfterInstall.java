package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * 영상 하드웨어 해독의 스위치를 따라 부품({@link VideoDecode})을 받아 놓거나 지운다 (ADR-0085). 앱이 뜰 때와 스위치가 바뀔 때 본다.
 * 놓는 것은 데스크톱이 돌아도 한다: 판마다 폴더가 달라 도는 것과 겹치지 않고, 데스크톱은 다음에 뜰 때 쓴다.
 * 지우는 것은 데스크톱이 꺼져 있을 때만 하고, 돌고 있으면 다시 뜰 때 {@link VideoDecode#tidy} 가 한다
 */
final class VideoDecodeAfterInstall implements AfterInstall {
    private static final String TAG = "PocketopGuestInstall";   // 설치의 로그와 한 이름

    private final GuestInstall install;
    private final InstallPort port;
    /** 켰지만 아직 놓지 못한 이유. 놓았거나 꺼져 있으면 null */
    private volatile Supplier<String> note;
    private final AtomicBoolean fetching = new AtomicBoolean();
    /** 다른 일이 줄을 잡고 있어 미뤘다: 그 일이 끝나면 다시 본다 */
    private final AtomicBoolean waiting = new AtomicBoolean();

    VideoDecodeAfterInstall(GuestInstall install, InstallPort port) {
        this.install = install;
        this.port = port;
    }

    @Override public GuestInstall.Job job() { return GuestInstall.Job.VIDEO_DECODE; }

    @Override public String note() { Supplier<String> n = note; return n == null ? null : n.get(); }

    private File downloads() { return new File(install.downloads(), "video-decode"); }

    private File zip() { return Fetch.file(downloads(), GuestManifest.VIDEO_DECODE, ".zip"); }

    /** 켜져 있는데 부품이 없거나, 꺼져 있는데 남아 있다 */
    private boolean todo() {
        File root = LinuxRuntime.root();
        return port.videoDecode() ? GuestState.read().desktopUsable() && !VideoDecode.installed(root) : VideoDecode.present(root);
    }

    @Override public void check() {
        if (!LinuxRuntime.available()) return;
        boolean wanted = port.videoDecode();
        if (!wanted || VideoDecode.installed(LinuxRuntime.root())) note = null;
        if (!todo()) {
            dropDownloads();
            return;
        }
        if (!fetching.compareAndSet(false, true)) return;
        install.spawn(() -> {
            try {
                if (wanted) {
                    note = ShownText.of(R.string.video_decode_getting)::get;
                    Fetch.prune(downloads(), GuestManifest.VIDEO_DECODE);
                    Fetch.download(GuestManifest.VIDEO_DECODE, zip(), null, null, 3000);
                } else if (port.desktopRunning()) {
                    return;   // 다시 띄울 때 지운다 (VideoDecode.tidy)
                }
                waiting.set(true);
                if (install.start(new JobRecord(job(), false, 1))) waiting.set(false);
                else if (wanted) note = ShownText.of(R.string.video_decode_busy)::get;
            } catch (IOException | RuntimeException e) {
                failed(e);
            } finally {
                fetching.set(false);
                // 받는 사이에 스위치가 바뀌었으면 그 확인은 여기서 막혔다
                if (wanted != port.videoDecode()) check();
            }
        });
    }

    @Override public void run() throws IOException {
        if (!todo()) return;   // 줄을 기다리는 사이에 스위치가 바뀌었다
        File root = LinuxRuntime.root();
        if (!port.videoDecode()) {
            if (port.desktopRunning()) return;
            VideoDecode.remove(root);
            Log.i(TAG, "영상 해독 부품을 지움");
            return;
        }
        File zip = zip();
        if (!zip.isFile()) return;   // 끊긴 일을 이어서 하는데 받은 것이 없다: 이어지는 check 가 받는다
        try {
            install.step(ShownText.of(R.string.video_decode_installing));
            VideoDecode.install(zip, root);
        } catch (IOException | RuntimeException e) {
            failed(e);
            throw e;
        }
        note = null;
        dropDownloads();
        Log.i(TAG, "영상 해독 부품을 놓음: " + GuestManifest.VIDEO_DECODE.name);
    }

    @Override public void jobEnded(GuestInstall.Job ended) {
        if (ended != job() && waiting.compareAndSet(true, false)) port.thread(this::check, "pocketop-video-check");
    }

    private void failed(Exception e) {
        String why = FailureText.text(e);
        note = ShownText.of(R.string.video_decode_failed, why)::get;
        Log.w(TAG, "영상 해독 부품을 놓지 못함: CPU 로 풀고 다음에 다시", e);
    }

    private void dropDownloads() {
        try {
            GuestInstall.deleteTree(downloads());
        } catch (IOException e) {
            Log.w(TAG, "받아 둔 영상 해독 부품을 지우지 못함", e);
        }
    }
}
