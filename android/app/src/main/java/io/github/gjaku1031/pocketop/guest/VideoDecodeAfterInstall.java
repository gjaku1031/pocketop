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
 * 영상 하드웨어 해독의 스위치를 따라 부품({@link VideoDecode})을 받아 놓거나 지운다 (ADR-0085). 앱이 뜰 때, 스위치가 바뀔 때, 우분투 일이 하나 끝날 때 본다.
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
    /** 받는 동안 다시 보라고 했다: 받는 폴더를 건드리지 않게 받기가 끝난 뒤에 본다 */
    private final AtomicBoolean again = new AtomicBoolean();
    /** 지난번에 실패했다: 제 일이 끝났다고 바로 되풀이하지 않는다 */
    private volatile boolean failed;

    VideoDecodeAfterInstall(GuestInstall install, InstallPort port) {
        this.install = install;
        this.port = port;
    }

    @Override public GuestInstall.Job job() { return GuestInstall.Job.VIDEO_DECODE; }

    @Override public String note() {
        Supplier<String> n = note;
        return n == null || VideoDecode.installed(LinuxRuntime.root()) ? null : n.get();
    }

    private File downloads() { return new File(install.downloads(), "video-decode"); }

    private File zip() { return Fetch.file(downloads(), GuestManifest.VIDEO_DECODE, ".zip"); }

    /** 켜져 있는데 부품이 없거나, 꺼져 있는데 남아 있다 */
    private boolean todo() {
        File root = LinuxRuntime.root();
        return port.videoDecode() ? GuestState.read().desktopUsable() && !VideoDecode.installed(root) : VideoDecode.present(root);
    }

    @Override public void check() {
        if (!LinuxRuntime.available()) return;
        again.set(true);
        if (!fetching.compareAndSet(false, true)) return;
        again.set(false);
        boolean wanted = port.videoDecode();
        if (!wanted || VideoDecode.installed(LinuxRuntime.root())) note = null;
        if (!todo()) {
            dropDownloads();
            checked(wanted);
            return;
        }
        install.spawn(() -> {
            try {
                failed = false;
                if (wanted) {
                    note = ShownText.of(R.string.video_decode_getting)::get;
                    Fetch.prune(downloads(), GuestManifest.VIDEO_DECODE);
                    Fetch.download(GuestManifest.VIDEO_DECODE, zip(), null, null, 3000);
                } else if (port.desktopRunning()) {
                    return;   // 다시 띄울 때 지운다 (VideoDecode.tidy)
                }
                if (!install.start(new JobRecord(job(), false, 1)) && wanted) note = ShownText.of(R.string.video_decode_busy)::get;
            } catch (IOException | RuntimeException e) {
                failed(e);
            } finally {
                checked(wanted);
            }
        });
    }

    /** 한 번의 확인이 끝났다. 그 사이에 다시 보라고 했거나 스위치가 바뀌었으면 그 확인은 막혔으니 이어서 본다 */
    private void checked(boolean wanted) {
        fetching.set(false);
        if (again.get() || wanted != port.videoDecode()) check();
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
        // 데스크톱이 이제 깔렸거나, 받아 놓고 줄을 기다렸거나, 제 일이 도는 동안 스위치가 바뀌었다
        if (LinuxRuntime.available() && todo() && !(ended == job() && failed)) port.thread(this::check, "pocketop-video-check");
    }

    private void failed(Exception e) {
        failed = true;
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
