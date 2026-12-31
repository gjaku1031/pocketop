package io.github.gjaku1031.pocketop.vm;

import android.os.ParcelFileDescriptor;
import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayControl;
import io.github.gjaku1031.pocketop.vm.VmClient.State;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * 가상 머신 하나를 켜고, 우분투가 답하기를 기다리고, 끈다. 안드로이드를 부르지 않는다: 기기의 일은 {@link Hypervisor} 와 {@link VmPhone} 뒤에 있다.
 * <p>
 * 스레드는 가상 머신마다 둘이다. {@code vm-life} 가 차례를 처음부터 끝까지 몰고, {@code vm-guard} 는 폰의 메모리를 보다가 끊는다. 끊는 일을 따로 둔
 * 까닭은 앞의 것이 답 없는 게스트를 기다리는 동안에도 끊을 수 있어야 해서다. 밖에서 온 것(끄기, 멈춤, 패닉)은 표시만 남기고 둘을 깨운다.
 * <p>
 * 우분투가 답하지 않는다고 켜진 뒤에 끄지는 않는다. 바쁘면 그럴 수 있고, 끄면 하던 일을 잃는다. 다시 붙기만 되풀이한다.
 */
final class VmEngine {
    private static final String TAG = "PocketopVm";
    /** 바라는 크기를 말하지 않았을 때의 메모리 (MB) */
    static final int DEFAULT_MB = 2048;
    /** 데스크탑이 뜨지 못하는 크기를 받지 않는다 (MB) */
    static final int MIN_MB = 1024;
    private static final int DEFAULT_CPUS = 6;
    /** 켠 뒤에도 폰에 남아 있어야 할 메모리 (MB) */
    static final int SPARE_MB = 2048;
    /** 도는 동안 폰의 메모리가 이보다 적으면 끈다 (MB) */
    static final int LOW_MB = 1536;
    /** 끄는 동안 이보다 적어지면 더 기다리지 않는다 (MB) */
    static final int WORST_MB = 1280;
    /** 디스크는 빈 데를 두고 만든 파일이라 게스트가 쓰면 폰의 자리가 준다. 이보다 적으면 켜지 않는다 (MB) */
    static final int STORAGE_MB = 1024;
    /** AOSP 의 {@code STOP_REASON_}: 게스트가 전원을 껐거나 다시 켜려 했다 */
    private static final int SHUTDOWN = 3, REBOOT = 5;
    /** AOSP 의 {@code STOP_REASON_}: 가상 머신을 돌리던 안드로이드의 프로세스가 죽었다. 가상 머신이 따라 끝났는지는 모른다 */
    private static final int SERVICE_DIED = -1;
    /** 끊었는데 멈췄다는 말이 오지 않았다 */
    private static final int UNCONFIRMED = -100;

    /** 기다리는 시간들 (ms). 시험은 줄여 쓴다 */
    static final class Times {
        /** 아직 듣지 않는 게스트에 다시 거는 틈 */
        long dial = 200;
        /** 켜진 뒤 끊긴 제어 연결을 다시 거는 틈 */
        long relink = 2000;
        /** 켜서 우분투가 답하기까지. 갑자기 꺼진 디스크를 살피는 시간이 들어간다 */
        long boot = 300_000;
        /** 끄라고 하고 다 꺼지기까지 */
        long powerOff = 30_000;
        /** 끄라는 말의 답 */
        long powerOffAnswer = 5000;
        /** 폰의 메모리를 보는 틈 */
        long guard = 1000;
        /** 메모리가 모자라 끄는 동안 보는 틈 */
        long guardLow = 100;
        /** 메모리가 모자랄 때 우분투가 디스크를 맞추고 꺼지기까지 */
        long low = 3000;
        /** 앞 가상 머신이 디스크를 놓기까지 */
        long disk = 10_000;
        /** 끊은 뒤 멈췄다는 말까지 */
        long killed = 5000;
    }

    private final VmFiles files;
    private final VmLog log;
    private final VmPhone phone;
    private final Hypervisor hypervisor;
    private final Times times;
    private final String appVersion;
    /** 바뀔 때마다 부른다. 이 객체의 잠금을 쥔 채이므로 맡기고 바로 돌아와야 한다 */
    private final Runnable changed;

    private State state;
    private VmWhy why;
    /** 지금 도는 것. 켜기 전과 꺼진 뒤에는 null */
    private Run run;
    /** 끄라고 했다 */
    private boolean stopAsked;
    /** 기다리지 말고 끄라고 했다 */
    private boolean forceAsked;
    /** 켤 때마다 하나씩 는다. 프로세스가 다시 떠도 겹치지 않게 시각에서 시작한다 */
    private long runs = System.currentTimeMillis();
    /** 끄는 동안 다시 켜라고 했으면 그 메모리. 아니면 0 */
    private int again;

    VmEngine(VmFiles files, VmLog log, VmPhone phone, Hypervisor hypervisor, Times times, String appVersion, Runnable changed) {
        this.files = files;
        this.log = log;
        this.phone = phone;
        this.hypervisor = hypervisor;
        this.times = times;
        this.appVersion = appVersion;
        this.changed = changed;
        boolean cut = files.markedOn();
        state = cut ? State.DIED : State.OFF;
        why = cut ? VmWhy.of(VmWhy.Kind.ABRUPT) : null;
    }

    /** 켜진 가상 머신 하나와 거기서 온 표시들. 칸은 모두 {@link VmEngine} 의 잠금으로 지킨다 */
    private final class Run implements Hypervisor.Events {
        final VmSpec spec;
        final long bootBy = now() + times.boot;
        Hypervisor.Machine machine;
        Control control;
        boolean stopped, panic, late, powerOffSent, low, kill;
        int reason;
        long lowMb;
        /** 이때까지 꺼지지 않으면 끊는다. 끄는 중이 아니면 0 */
        long offBy;

        Run(VmSpec spec) { this.spec = spec; }

        @Override public void stopped(int why) {
            synchronized (VmEngine.this) {
                if (stopped) return;
                stopped = true;
                reason = why;
                VmEngine.this.notifyAll();
            }
        }

        @Override public void console(byte[] b, int len) {
            if (!log.console(b, len)) return;
            synchronized (VmEngine.this) {
                panic = kill = true;
                VmEngine.this.notifyAll();
            }
        }
    }

    /** 제어 연결 하나. 끊긴 것을 듣는 쪽이다 */
    private final class Control implements RelayControl.Listener {
        private final Run run;
        RelayControl wire;
        boolean gone;

        Control(Run run) { this.run = run; }

        // 읽는 스레드다. 여기서 RelayControl.ask 를 부르면 그 답을 읽을 스레드가 없어 한도까지 멎는다
        @Override public void event(String name, JSONObject event) { Log.i(TAG, "게스트의 사건: " + name); }

        @Override public void closed() {
            synchronized (VmEngine.this) {
                gone = true;
                if (run.control != this) return;
                run.control = null;
                VmEngine.this.notifyAll();
                changed.run();
            }
        }
    }

    private static long now() { return System.nanoTime() / 1_000_000; }

    /** @return 지금 */
    synchronized VmStatus status() {
        VmSpec s = run == null ? null : run.spec;
        return new VmStatus(state, why, s == null ? 0 : s.memMb(), s == null ? 0 : s.cpus(), s != null && s.network(),
                run != null && run.control != null, phone.limitMb(), runs);
    }

    private void set(State now, VmWhy because) {
        state = now;
        why = because;
        changed.run();
    }

    /**
     * 켠다. 이미 켜져 있거나 켜는 중이면 아무 일 없고, 끄는 중이면 다 꺼진 뒤에 켠다. 안 되면 상태와 까닭으로 알린다.
     *
     * @param memMb 메모리 (MB). 0 이면 {@link #DEFAULT_MB}
     */
    synchronized void start(int memMb) {
        int mb = memMb == 0 ? DEFAULT_MB : memMb;
        if (state == State.STOPPING) again = mb;
        else if (state == State.OFF || state == State.DIED) begin(mb);
    }

    private void begin(int memMb) {
        stopAsked = forceAsked = false;
        again = 0;
        runs++;
        set(State.STARTING, null);
        Thread t = new Thread(() -> life(memMb), "vm-life");
        t.start();
    }

    /**
     * 끈다. 우분투에 끄라고 하고, 다 꺼지지 않으면 끊는다.
     *
     * @param force 묻지 않고 바로 끊을지. 쓰던 파일이 상할 수 있다
     */
    synchronized void stop(boolean force) {
        again = 0;
        if (state == State.OFF || state == State.DIED) return;
        stopAsked = true;
        forceAsked |= force;
        if (run != null && run.offBy == 0) run.offBy = now() + times.powerOff;
        if (state != State.STOPPING) set(State.STOPPING, null);
        notifyAll();
    }

    private synchronized Hypervisor.Machine machine() throws IOException {
        if (run == null || run.machine == null || run.stopped) throw new IOException("the virtual machine is not running");
        return run.machine;
    }

    /**
     * 게스트의 포트에 붙는다.
     *
     * @param port 게스트의 포트
     * @return 날 소켓. 받은 쪽이 닫는다
     * @throws IOException 꺼졌거나 아직 듣지 않음
     */
    ParcelFileDescriptor socket(int port) throws IOException { return machine().socket(port); }

    /** @return 공유 창의 fd. 닫지 않는다. 꺼져 있으면 던진다 */
    ParcelFileDescriptor window() throws IOException { return machine().window(); }

    /** @return 공유 창의 크기 (바이트). 꺼져 있으면 0 */
    synchronized long windowBytes() { return run == null ? 0 : run.spec.windowBytes(); }

    // ================= 차례 (vm-life) =================

    private void life(int memMb) {
        State end;
        VmWhy because;
        try {
            Run r = launch(prepare(memMb));
            if (r == null) {
                end = State.OFF;
                because = null;
            } else {
                because = untilStopped(r);
                end = because == null || because.kind() == VmWhy.Kind.FORCED || because.kind() == VmWhy.Kind.GUEST_OFF ? State.OFF : State.DIED;
            }
        } catch (VmWhy.Refused e) {
            Log.w(TAG, "켜지 않음", e);
            end = State.OFF;
            because = e.why;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "켜지 못함", e);
            log.say("could not start: " + e);
            end = State.OFF;
            because = VmWhy.of(VmWhy.Kind.START);
        }
        log.say("off" + (because == null ? "" : ": " + because));
        log.close();
        synchronized (this) {
            run = null;
            int next = again;
            set(end, because);
            if (next != 0) begin(next);
        }
    }

    /** 켜도 되는지 살피고 파일을 갖춘다 */
    private VmSpec prepare(int memMb) throws IOException {
        VmWhy no = phone.refusal();
        if (no != null) throw no.refused();
        int limit = phone.limitMb();
        if (memMb < MIN_MB || memMb > limit) throw VmWhy.of(VmWhy.Kind.SIZE, memMb, MIN_MB, limit).refused();
        List<String> missing = files.missing();
        if (!missing.isEmpty()) throw VmWhy.of(VmWhy.Kind.MISSING, String.join(", ", missing)).refused();
        long free = phone.freeMb(files.dir());
        if (free < STORAGE_MB) throw VmWhy.of(VmWhy.Kind.STORAGE, free, STORAGE_MB).refused();
        files.unpack();
        if (files.markedOn()) waitForDisks();
        long available = phone.availableMb();
        if (available < memMb + SPARE_MB) throw VmWhy.of(VmWhy.Kind.MEMORY, available, memMb + SPARE_MB).refused();
        return new VmSpec(files.kernel(), files.initrd(), files.disks(), memMb, Math.max(1, Math.min(DEFAULT_CPUS, phone.cores())), true);
    }

    /** 앞 가상 머신이 멈춘 것을 보지 못했다: 디스크를 놓을 때까지 기다린다 */
    private void waitForDisks() throws IOException {
        long by = now() + times.disk;
        for (File disk : files.disks()) {
            while (phone.inUse(disk)) {
                synchronized (this) {
                    if (stopAsked) return;
                    if (now() > by) throw VmWhy.of(VmWhy.Kind.DISK_BUSY).refused();
                    pause(times.dial);
                }
            }
        }
    }

    /** @return 켜진 것. 켜기 전에 끄라고 했으면 null */
    private Run launch(VmSpec spec) throws IOException {
        synchronized (this) {
            if (stopAsked) return null;
        }
        log.begin();
        files.mark(true, spec.memMb());
        Run r = new Run(spec);
        try {
            r.machine = hypervisor.start(spec, r);
        } catch (IOException e) {
            // 네트워크는 안드로이드의 다른 서비스가 만들어 주는 것이라 그것만 안 될 수 있다. 우분투는 네트워크 없이도 쓴다
            Log.w(TAG, "네트워크를 달고 켜지 못해 없이 켬", e);
            log.say("could not start with a network, trying without: " + e);
            try {
                waitForDisks();   // 켜졌다가 실패로 친 것이 아직 디스크를 쥐고 있을 수 있다
                r = new Run(spec.offline());
                r.machine = hypervisor.start(r.spec, r);
            } catch (IOException | RuntimeException failed) {
                if (files.disks().stream().noneMatch(phone::inUse)) files.mark(false, 0);
                throw failed;
            }
        }
        VmSpec s = r.spec;
        Log.i(TAG, "켬: " + s.memMb() + "MB, 코어 " + s.cpus() + ", 네트워크 " + s.network());
        log.say("started: " + s.memMb() + " MB, " + s.cpus() + " cores, network " + (s.network() ? "on" : "off") + ", " + String.join(" ", s.params()));
        synchronized (this) {
            run = r;
            changed.run();
        }
        Run guarded = r;
        new Thread(() -> guard(guarded), "vm-guard").start();
        return r;
    }

    /** 우분투에 붙고, 끊기면 다시 붙고, 끄라고 하면 전한다. 멈출 때까지 */
    private VmWhy untilStopped(Run r) {
        while (true) {
            boolean powerOff;
            synchronized (this) {
                if (r.stopped) break;
                powerOff = (stopAsked || r.low) && r.control != null && !r.powerOffSent;
                // 바로 끊으라고 했으면 지킴이가 끊기를 기다린다: 여기가 먼저 깨어도 우분투에 말하지 않는다
                if (r.kill || forceAsked || !powerOff && (r.control != null || r.powerOffSent)) {
                    pause(times.guard);
                    continue;
                }
                if (powerOff) r.powerOffSent = true;
            }
            if (powerOff) powerOff(r);
            else dial(r);
        }
        try {
            if (r.control != null) r.control.wire.close();
            r.machine.release();
            // 멈춘 것을 보지 못했으면 표시를 남긴다: 다음에 켤 때 디스크를 놓았는지 먼저 본다
            if (r.reason != UNCONFIRMED && r.reason != SERVICE_DIED) files.mark(false, 0);
        } catch (IOException e) {
            Log.w(TAG, "꺼진 뒤를 치우지 못함", e);
        }
        return because(r);
    }

    private void powerOff(Run r) {
        RelayControl wire;
        synchronized (this) {
            if (r.control == null) {
                r.powerOffSent = false;
                return;
            }
            wire = r.control.wire;
        }
        try {
            log.say("asking Ubuntu to power off");
            wire.powerOff(r.low, times.powerOffAnswer);
        } catch (IOException e) {
            // 끊겼으면 다시 걸어 한 번 더 말한다. 답이 늦을 뿐이면 두 번 말해도 하나로 친다
            Log.w(TAG, "끄라는 말에 답이 없음", e);
            synchronized (this) {
                r.powerOffSent = false;
                pause(times.dial);
            }
        }
    }

    private void dial(Run r) {
        Control c = new Control(r);
        try {
            c.wire = RelayControl.connect(r.machine, appVersion, c);
        } catch (IOException e) {
            synchronized (this) {
                if (!r.stopped && !r.kill) pause(state == State.UP ? times.relink : times.dial);
            }
            return;
        }
        if (!c.wire.sameProtocol()) Log.w(TAG, "게스트의 규약 판이 다름: 끄기만 된다");
        log.say("Ubuntu answers");
        synchronized (this) {
            if (c.gone) return;   // 붙자마자 끊겼다
            r.control = c;
            if (state == State.STARTING) set(State.UP, null);
            else changed.run();
        }
    }

    private VmWhy because(Run r) {
        synchronized (this) {
            Log.i(TAG, "꺼짐: 까닭 " + r.reason + ", 끊음 " + r.kill);
            if (r.panic) return VmWhy.of(VmWhy.Kind.PANIC);
            if (r.low) return VmWhy.of(VmWhy.Kind.LOW_MEMORY, r.lowMb);
            if (stopAsked) return r.kill && !forceAsked ? VmWhy.of(VmWhy.Kind.FORCED, times.powerOff / 1000) : null;
            if (r.late) return VmWhy.of(VmWhy.Kind.NO_ANSWER, times.boot / 60_000);
            return r.reason == SHUTDOWN || r.reason == REBOOT ? VmWhy.of(VmWhy.Kind.GUEST_OFF) : VmWhy.of(VmWhy.Kind.DIED, r.reason);
        }
    }

    // ================= 지킴이 (vm-guard) =================

    /**
     * 폰의 메모리를 보고, 답 없는 게스트의 한도도 재서 끊는다. 끊는 곳은 여기 하나다.
     * <p>
     * 메모리가 선 아래로 가도 곧바로 끊지는 않고 {@link Times#low} 동안 우분투가 디스크를 맞추고 꺼지게 둔다. 1536MB 가 남은 때는 안드로이드가 아직 뒤의
     * 앱을 죽여 버티는 때라 3초는 있고, 그 동안에도 {@link #WORST_MB} 아래로 가면 바로 끊는다. 폰이 죽는 것이 디스크가 상하는 것보다 나쁘다.
     */
    private void guard(Run r) {
        while (true) {
            long available = phone.availableMb();
            synchronized (this) {
                if (r.stopped) return;
                if (stopAsked && r.offBy == 0) r.offBy = now() + times.powerOff;   // 켜는 사이에 끄라고 했다
                if (!r.low && available < LOW_MB) {
                    r.low = true;
                    r.lowMb = available;
                    r.offBy = now() + times.low;
                    Log.w(TAG, "폰의 메모리가 " + available + "MB 라 끔");
                    log.say("the phone has only " + available + " MB of memory left, powering off");
                    if (state != State.STOPPING) set(State.STOPPING, VmWhy.of(VmWhy.Kind.LOW_MEMORY, available));
                    notifyAll();
                }
                r.late = state == State.STARTING && now() > r.bootBy;
                // 메모리가 모자란데 말할 길이 없으면 기다려도 얻는 것이 없다
                boolean hopeless = r.low && (available < WORST_MB || r.control == null && !r.powerOffSent);
                r.kill |= forceAsked || r.late || hopeless || r.offBy != 0 && now() > r.offBy;
                if (!r.kill) {
                    pause(r.low ? times.guardLow : times.guard);
                    continue;
                }
            }
            break;
        }
        log.say("cutting the power");
        r.machine.kill();
        synchronized (this) {
            long by = now() + times.killed;
            while (!r.stopped && now() < by) pause(times.dial);
        }
        r.stopped(UNCONFIRMED);   // 이미 멈췄으면 아무 일 없다
    }

    /** 잠금을 쥔 채 부른다. 깨우면 바로 돌아온다 */
    private void pause(long ms) {
        try {
            wait(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);   // 이 스레드들을 끊는 곳은 없다
        }
    }
}
