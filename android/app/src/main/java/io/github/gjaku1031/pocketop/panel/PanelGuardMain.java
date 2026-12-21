package io.github.gjaku1031.pocketop.panel;

import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 지킴이 프로세스 (셸 uid, 일꾼 상주가 띄운다: {@link PanelHands#guard}). 패널이 꺼져 있는 동안만 산다. 규칙은 {@link PanelGuard}, 여기는 폰에 닿는 일이다.
 * 앱·상주와 따로 떠서 어느 쪽이 죽어도 남는다. 입력 장치는 읽기만 하고 독점하지 않는다: 이 프로세스가 죽어도 전원 버튼은 안드로이드가 받는다.
 * 로그 태그 {@value PanelHands#TAG}.
 */
@NotShown("셸 프로세스의 로그와 표준 출력")
public final class PanelGuardMain implements PanelGuard.Phone {
    static final String RUN = "run";
    private static final String MAIN = PanelGuardMain.class.getName();
    /** 커널이 주는 사건 하나의 크기: 시각 칸이 long 둘이다 (64비트 24, 32비트 16) */
    private static final int RECORD_BYTES = System.getProperty("os.arch", "").contains("64") ? 24 : 16;

    /** 연 입력 장치 */
    private record Open(FileDescriptor fd, WakeDevices.Device device) { }

    private final PanelHands hands;
    private final int uid;
    private final WakeKeys keys = new WakeKeys();
    private final List<Open> inputs = new ArrayList<>();
    private final byte[] buf = new byte[RECORD_BYTES * 64];
    /** 띄운 상주. 표준 입력이 닫힌 것을 놓쳐도 부모가 바뀐 것으로 안다 */
    private final int resident = Os.getppid();
    private final Buzz buzz = new Buzz();
    private long sampleAt;
    private int app;

    private PanelGuardMain(PanelHands hands, int uid) {
        this.hands = hands;
        this.uid = uid;
    }

    /**
     * {@code app_process} 가 부르는 진입점.
     *
     * @param args {@code run <APK 경로> <앱 패키지> <앱 uid>}
     */
    public static void main(String[] args) {
        if (args.length != 4 || !args[0].equals(RUN) || !args[3].matches("\\d{1,9}")) System.exit(2);
        try {
            // adb 연결이나 상주의 세션이 끝나도 남게
            Os.setsid();
        } catch (ErrnoException e) {
            Log.w(PanelHands.TAG, "setsid 실패", e);
        }
        Log.i(PanelHands.TAG, "지킴이 시작: pid " + android.os.Process.myPid());
        PanelState end = new PanelGuard(new PanelGuardMain(new PanelHands(args[1], args[2]), Integer.parseInt(args[3]))).run();
        Log.i(PanelHands.TAG, "지킴이 끝: " + end.line());
        System.exit(0);
    }

    /** @return 지금 도는 지킴이가 있다 */
    static boolean running() {
        return !io.github.gjaku1031.pocketop.door.Residents.running(android.os.Process.myPid(), MAIN, RUN).isEmpty();
    }

    @Override public String prepare() {
        app = hands.appPid(uid);
        try {
            hands.vibrating();
        } catch (RuntimeException e) {
            Log.w(PanelHands.TAG, "진동 상태를 읽지 못함", e);
            return "vibration-unknown";   // 진동으로 둔 폰에 전화가 와도 모른다
        }
        boolean touch = false, buttons = false;
        for (WakeDevices.Device d : WakeDevices.pick(hands.inputs())) {
            try {
                inputs.add(new Open(Os.open(d.path(), OsConstants.O_RDONLY | OsConstants.O_NONBLOCK | OsConstants.O_CLOEXEC, 0), d));
                touch |= d.touch();
                buttons |= d.keys();
            } catch (ErrnoException e) {
                Log.w(PanelHands.TAG, "장치를 열지 못함: " + d.path(), e);
            }
        }
        return touch && buttons ? null : "no-input";
    }

    @Override public void power(boolean on) { hands.power(on); }
    @Override public PanelDump.Mode mode() { return hands.mode(); }
    @Override public boolean awake() { return hands.awake(); }
    @Override public boolean app() { return app != 0 && hands.isApp(app); }
    @Override public boolean monitor() { return hands.monitor(); }
    @Override public void arm() { keys.arm(now()); }
    @Override public void wakeAndroid() { hands.wakeAndroid(); }
    @Override public boolean note(PanelState s) { return PanelHands.note(s); }
    @Override public long now() { return PanelHands.now(); }
    @Override public void sleep(long ms) { SystemClock.sleep(ms); }

    @Override public void say(PanelState s) {
        System.out.println(s.line());
        System.out.flush();
    }

    @Override public PanelGuard.Why await(long ms) {
        long end = now() + ms;
        for (long left = ms; left > 0; left = end - now()) {
            if (now() >= sampleAt) {
                sampleAt = now() + Buzz.SAMPLE_MS;
                if (buzz.sample(hands.vibrating())) return PanelGuard.Why.RINGING;
            }
            StructPollfd[] fds = new StructPollfd[inputs.size() + 1];
            for (int i = 0; i < fds.length; i++) {
                fds[i] = new StructPollfd();
                fds[i].fd = i == 0 ? FileDescriptor.in : inputs.get(i - 1).fd();
                fds[i].events = (short) OsConstants.POLLIN;
            }
            try {
                Os.poll(fds, (int) Math.min(left, Buzz.SAMPLE_MS));
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.EINTR) continue;
                throw new IllegalStateException("poll", e);
            }
            if (fds[0].revents != 0) return resident();
            Iterator<Open> it = inputs.iterator();
            for (int i = 1; i < fds.length; i++) {
                Open o = it.next();
                if (fds[i].revents == 0) continue;
                PanelGuard.Why w = read(o);
                if (w == PanelGuard.Why.INPUT_LOST) {
                    close(o);
                    it.remove();
                    // 꽂았다 뺀 키보드는 잃어도 된다. 폰의 터치나 버튼을 잃으면 켠다
                    if (inputs.stream().noneMatch(x -> x.device().touch()) || inputs.stream().noneMatch(x -> x.device().keys())) return w;
                } else if (w != null) {
                    return w;
                }
            }
        }
        return Os.getppid() == resident ? null : PanelGuard.Why.RESIDENT_GONE;
    }

    /** 상주의 말. 글이 오면 켜 달라는 것이고, 끝(0)이면 상주가 죽었다 */
    private PanelGuard.Why resident() {
        try {
            return Os.read(FileDescriptor.in, buf, 0, buf.length) > 0 ? PanelGuard.Why.ASKED : PanelGuard.Why.RESIDENT_GONE;
        } catch (ErrnoException | IOException e) {
            return PanelGuard.Why.RESIDENT_GONE;
        }
    }

    private PanelGuard.Why read(Open o) {
        try {
            int n = Os.read(o.fd(), buf, 0, buf.length);
            ByteBuffer b = ByteBuffer.wrap(buf).order(ByteOrder.nativeOrder());
            PanelGuard.Why found = null;
            for (int at = 0; at + RECORD_BYTES <= n; at += RECORD_BYTES) {
                int type = b.getShort(at + RECORD_BYTES - 8) & 0xffff, code = b.getShort(at + RECORD_BYTES - 6) & 0xffff;
                PanelGuard.Why w = keys.on(type, code, b.getInt(at + RECORD_BYTES - 4), now(), o.device().touch());
                if (found == null) found = w;
            }
            return found;
        } catch (ErrnoException e) {
            return e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR ? null : PanelGuard.Why.INPUT_LOST;
        } catch (IOException e) {
            return null;
        }
    }

    private static void close(Open o) {
        try { Os.close(o.fd()); } catch (ErrnoException e) { Log.w(PanelHands.TAG, "장치를 닫지 못함", e); }
    }
}
