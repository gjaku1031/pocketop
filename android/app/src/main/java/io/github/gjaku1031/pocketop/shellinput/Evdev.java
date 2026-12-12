package io.github.gjaku1031.pocketop.shellinput;

import android.annotation.SuppressLint;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;
import java.util.concurrent.TimeUnit;

/**
 * 리눅스 입력 장치({@code /dev/input/eventN}) 하나 (ADR-0037). 셸 uid 는 input 그룹이라 열 수 있다. 셸 프로세스에서만 쓴다.
 * <p>
 * <b>자바만으로 하는 일의 한계</b> (ADR-0037 결정 5): 이 프로세스는 app_process 로 뜬 자바라 제 네이티브 코드가 없다.
 * ioctl 은 정수 하나의 주소를 넘기는 {@code Os.ioctlInt} 뿐이다.
 * <ul>
 * <li>독점({@code EVIOCGRAB})은 인자가 0 이 아니면 걸린다. 주소는 0 이 아니니 <b>거는 것만 되고 푸는 것은 닫기뿐이다</b>.</li>
 * <li>눌린 키({@code EVIOCGKEY})는 버퍼가 있어야 해 묻지 못한다: {@code getevent -p} 의 글에서 읽는다 ({@link KeySnapshot}).</li>
 * <li>사건의 시각을 단조 시계로 바꾸지({@code EVIOCSCLOCKID}) 못한다: 읽은 때를 쓴다 ({@link InputWire}).</li>
 * </ul>
 */
@NotShown("셸 프로세스의 로그")
final class Evdev implements InputRelay.Device {
    /** linux/input.h 의 {@code _IOW('E', 0x90, int)} */
    private static final int EVIOCGRAB = 0x40044590;
    /** 커널이 주는 사건 하나의 크기: 시각 칸이 프로세스의 long 둘이다 (64비트 24, 32비트 16) */
    static final int RECORD_BYTES = System.getProperty("os.arch", "").contains("64") ? 24 : 16;
    /** PATH 를 타지 않게 절대 경로로 */
    private static final String GETEVENT = "/system/bin/getevent";

    private final String path;
    private FileDescriptor fd;

    private Evdev(String path, FileDescriptor fd) { this.path = path; this.fd = fd; }

    /** 독점하지 않은 채 연다. 못 열면 null */
    static Evdev open(String node) {
        String path = "/dev/input/" + node;
        try {
            return new Evdev(path, Os.open(path, OsConstants.O_RDONLY | OsConstants.O_NONBLOCK | OsConstants.O_CLOEXEC, 0));
        } catch (ErrnoException e) {
            Log.w(InputRelay.TAG, "장치를 열지 못함: " + path, e);
            return null;
        }
    }

    /** 고리가 기다릴 fd. 닫았으면 null */
    FileDescriptor fd() { return fd; }

    // 숨은 API 다: 안드로이드 12 부터는 (fd, cmd), 그 전은 (fd, cmd, Int32Ref). 셸 uid 의 app_process 에서만 돌아 숨은 API 제한이 없다
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})
    @Override public boolean grab() {
        if (fd == null) return false;
        try {
            try {
                Os.class.getMethod("ioctlInt", FileDescriptor.class, int.class).invoke(null, fd, EVIOCGRAB);
            } catch (NoSuchMethodException e) {
                Class<?> ref = Class.forName("android.system.Int32Ref");
                Os.class.getMethod("ioctlInt", FileDescriptor.class, int.class, ref).invoke(null, fd, EVIOCGRAB, ref.getConstructor(int.class).newInstance(1));
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            // 남이 이미 독점했으면 EBUSY 가 InvocationTargetException 안에 온다
            Log.w(InputRelay.TAG, "독점하지 못함: " + path, e);
            return false;
        }
    }

    @Override public int read(byte[] buf) {
        if (fd == null) return -1;
        try {
            return Os.read(fd, buf, 0, buf.length);
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) return 0;
            // 뽑힌 장치는 ENODEV
            Log.i(InputRelay.TAG, "장치를 읽지 못함: " + path, e);
            return -1;
        } catch (IOException e) {
            return 0;
        }
    }

    @Override public BitSet keysDown() {
        Process p = null;
        try {
            p = new ProcessBuilder(GETEVENT, "-p", path).redirectErrorStream(true).start();
            // -p 는 장치를 열어 한 번 찍고 끝난다. 글이 짧아(파이프 버퍼보다) 끝난 뒤에 읽어도 막히지 않는다: 끝나지 않으면 읽지 않는다
            if (!p.waitFor(2, TimeUnit.SECONDS)) {
                Log.w(InputRelay.TAG, "getevent 가 끝나지 않음: " + path);
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < (1 << 20)) out.write(buf, 0, n);
            }
            return KeySnapshot.parse(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(InputRelay.TAG, "getevent 를 돌리지 못함", e);
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (p != null) p.destroy();
        }
    }

    @Override public void close() {
        if (fd == null) return;
        try {
            Os.close(fd);
        } catch (ErrnoException e) {
            Log.w(InputRelay.TAG, "장치를 닫지 못함: " + path, e);
        }
        fd = null;
    }
}
