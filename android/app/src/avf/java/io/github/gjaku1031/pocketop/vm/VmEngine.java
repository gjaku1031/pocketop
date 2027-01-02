package io.github.gjaku1031.pocketop.vm;

import android.os.ParcelFileDescriptor;
import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayControl;
import io.github.gjaku1031.pocketop.relay.RelayException;
import io.github.gjaku1031.pocketop.vm.VmClient.State;
import io.github.gjaku1031.pocketop.vm.VmClient.Ubuntu;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * 가상 머신 하나를 켜고, 우분투가 답하기를 기다리고, 끈다. 안드로이드를 부르지 않는다: 기기의 일은 {@link Hypervisor} 와 {@link VmPhone} 뒤에 있다.
 * <p>
 * 스레드는 가상 머신마다 둘이다. {@code vm-life} 가 차례를 처음부터 끝까지 몰고, {@code vm-guard} 는 폰의 메모리를 보다가 끊는다. 폰의 램을 스왑으로 주면
 * 그것을 담는 {@code vm-swap} 이 하나 더 있다. 끊는 일을 따로 둔
 * 까닭은 앞의 것이 답 없는 게스트를 기다리는 동안에도 끊을 수 있어야 해서다. 밖에서 온 것(끄기, 멈춤, 패닉)은 표시만 남기고 둘을 깨운다.
 * <p>
 * 켜라고 한 것이 멈춘 것을 보기 전에는 어느 길로도 새것을 켜지 않는다: 둘이 한 디스크에 쓰면 디스크가 상하고, 메모리가 겹치면 폰이 멎을 수 있다.
 * 이것을 지키는 상태는 {@link VmFiles#markedOn} 하나다. 켜는 곳은 {@link #boot} 뿐이고 표시가 있으면 디스크를 놓은 것을 봐야 지나간다. 물어볼 수 없으면 켜지 않는다: 폰이 다시 켜지면 풀린다. 이
 * 프로세스가 켠 것은 끊은 뒤에도 멈춤이 올 때까지 {@link State#STOPPING} 에 머문다.
 * <p>
 * 우분투가 답하지 않는다고 켜진 뒤에 끄지는 않는다. 바쁘면 그럴 수 있고, 끄면 하던 일을 잃는다. 다시 붙기만 되풀이한다.
 */
final class VmEngine {
    private static final String TAG = "PocketopVm";
    /** 바라는 크기를 말하지 않았을 때의 메모리 (MB) */
    static final int DEFAULT_MB = 2048;
    /** 데스크탑이 뜨지 못하는 크기를 받지 않는다 (MB) */
    static final int MIN_MB = 1024;
    /** 우분투에 주는 코어의 수. 폰의 코어가 적으면 {@link #PHONE_CPUS} 를 남기고 준다 */
    private static final int DEFAULT_CPUS = 8;
    /** 우분투에 주지 않고 폰의 몫으로 남기는 코어 */
    private static final int PHONE_CPUS = 2;
    /** 켠 뒤에도 폰에 남아 있어야 할 메모리 (MB) */
    static final int SPARE_MB = 2048;
    /** 도는 동안 폰의 메모리가 이보다 적으면 끈다 (MB) */
    static final int LOW_MB = 1536;
    /** 끄는 동안 이보다 적어지면 더 기다리지 않는다 (MB) */
    static final int WORST_MB = 1280;
    /** 디스크는 빈 데를 두고 만든 파일이라 게스트가 쓰면 폰의 자리가 준다. 이보다 적으면 켜지 않는다 (MB) */
    static final int STORAGE_MB = 1024;
    /** 폰의 시각이 이만큼 움직였으면 우분투에 다시 보낸다 (ms). 우분투는 50 안쪽이면 두고, 재는 두 시계 사이에도 몇 밀리초가 낀다 */
    private static final int CLOCK_MS = 200;
    /** AOSP 의 {@code STOP_REASON_}: 게스트가 전원을 껐거나 다시 켜려 했다 */
    private static final int SHUTDOWN = 3, REBOOT = 5;
    /** 앱의 다른 프로세스에 넘기는 사건. 꼴은 vm/system/README.md 의 "앱에 알리는 것", {@code ports} 는 docs/avf/PROTOCOL.md */
    private static final Set<String> SHOWN = Set.of("boot", "install", "desktop", "ports", "swap", "oom");
    /** AOSP 의 {@code STOP_REASON_}: 가상 머신을 돌리던 안드로이드의 프로세스가 죽었다. 가상 머신이 따라 끝났는지는 모른다 */
    private static final int SERVICE_DIED = -1;
    /** 붙잡힌 메모리가 이만큼 더 늘 때마다 기록에 적는다 (MB) */
    private static final int PINNED_SAY_MB = 128;
    /** 폰의 zram 으로 보낸 것이 이만큼 (MB) 늘 때마다 적는다 */
    private static final int OUT_SAY_MB = 512;
    /** 폰에 남은 메모리가 {@link SwapPlan#HURRY_MB} 아래에서 이만큼 (MB) 줄 때마다, 드라이버가 쥔 것이 {@link #POOL_SAY_MB} 만큼 늘 때마다 몫들을 적는다 */
    private static final int LOW_SAY_MB = 256, POOL_SAY_MB = 512;

    /** {@link #watched} 의 일 가운데 남은 메모리를 읽는 것 */
    private static final String AVAILABLE = "free memory";

    /** 켜진 우분투에 무엇을 붙이는 쪽 */
    interface Linked {
        /**
         * 켜졌고 제어가 이어졌다. 끊겼다 다시 이어질 때도 온다. 바로 돌아와야 한다.
         *
         * @param machine 켜진 가상 머신
         * @param wire    제어 연결. 규약의 판이 같다
         */
        void on(Hypervisor.Machine machine, RelayControl wire);

        /** 다 꺼졌다. 켜지 못했을 때도 온다. 둘 다 던져도 우분투는 그대로 돈다 */
        void off();
    }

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
        /** 시계를 맞추라는 말의 답 */
        long clockAnswer = 2000;
        /** 폰의 메모리를 보는 틈 */
        long guard = 1000;
        /** 남은 메모리가 {@link SwapPlan#HURRY_MB} 아래일 때 보는 틈: 1초면 스왑만으로도 1GB 가 준다 */
        long guardNear = 250;
        /** 쉬는 앱을 정리해 달라고 하고 답을 기다리는 한도. 정리는 몇 초 걸린다 */
        long makeRoom = 15_000;
        /** 메모리가 모자라 끄는 동안 보는 틈 */
        long guardLow = 100;
        /** 메모리가 모자랄 때 우분투가 디스크를 맞추고 꺼지기까지 */
        long low = 3000;
        /** 스왑이 붙지 않았을 때 다시 거는 틈과, 그만 거는 때. 우분투는 120초를 기다린다 (vm/system/payload/bin/pocketop-swap) */
        long swapRedial = 5000, swapBy = 90_000;
        /** 앞 가상 머신이 디스크를 놓기까지 */
        long disk = 10_000;
        /** 앞 가상 머신이 멈춘 뒤 그것이 쓰던 폰의 메모리가 돌아오기까지 */
        long room = 10_000;
        /** 끊은 뒤 멈췄다는 말까지. 지나면 멈춘 것을 보지 못했다고 하고 다시 끊는다 */
        long killed = 5000;
        /** 폰이 꺼질 때 우분투의 서비스가 끝나기를 기다리는 동안. 안드로이드는 폰을 끄기 전에 앱을 10초까지만 기다린다 */
        long phoneOff = 5000;
        /** 폰의 메모리를 이만큼 잇달아 보지 못하면 끈다. 그동안에는 스왑을 더 담지 않는다. 잠깐 못 본 것으로는 끄지 않는다 */
        long blind = 30_000;
    }

    private final VmFiles files;
    private final VmLog log;
    private final VmPhone phone;
    private final Hypervisor hypervisor;
    private final Times times;
    private final String appVersion;
    /** 바뀔 때마다 부른다. 이 객체의 잠금을 쥔 채이므로 맡기고 바로 돌아와야 한다 */
    private final Runnable changed;
    private final Linked linked;
    private final SwapHost swaps;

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
    /** 끄는 동안 다시 켜라고 했으면 그것. 아니면 null */
    private Wish again;
    /** 켜라는 말을 거절하는 중 ({@link #hold}) */
    private boolean held;
    /** 이때까지는 바로 앞에 멈춘 것이 쓰던 메모리가 아직 돌아오는 중일 수 있다 ({@link #now}). 켠 적이 없으면 지난 때다 */
    private long roomBy = now() - 1;
    /** 앞에 돌던 것이 제대로 꺼지지 못한 까닭 */
    private VmWhy before;
    /** 폰의 쉬는 앱을 정리해 달라고 한 것 */
    private final RoomAsk room = new RoomAsk();
    /** 답을 기다리는 부탁이 있다. 켜기만 기다린다: 도는 동안에는 답이 오지 않아도 때가 되면 또 부탁한다 */
    private boolean roomDue;
    /** {@link VmFiles#lessMb} */
    private int lessMb;
    /** 폰이 꺼진다: 이때까지 꺼지지 않은 우분투는 서비스를 기다리지 않게 한다. 아니면 0 */
    private long hurryAt;

    VmEngine(VmFiles files, VmLog log, VmPhone phone, Hypervisor hypervisor, Times times, String appVersion, Runnable changed, Linked linked, SwapHost swaps) {
        this.files = files;
        this.log = log;
        this.phone = phone;
        this.hypervisor = hypervisor;
        this.times = times;
        this.appVersion = appVersion;
        this.changed = changed;
        this.linked = linked;
        this.swaps = swaps;
        if (!files.markedOn()) {
            why = files.lastCut();
        } else if (files.rebooted(phone.boots(), phone.upMs())) {
            why = VmWhy.of(VmWhy.Kind.PHONE_OFF);
            try {
                files.markRebooted(MIN_MB);
            } catch (IOException e) {
                Log.w(TAG, "폰이 다시 켜진 것을 적지 못함", e);
            }
        } else {
            why = VmWhy.of(VmWhy.Kind.ABRUPT);
        }
        before = why;
        lessMb = files.lessMb();
        state = ended(why);
    }

    /**
     * 켜라는 말.
     *
     * @param memMb  메모리 (MB)
     * @param chosen 메모리를 사람이 골랐다
     * @param permit 디스크를 만들어도 된다는 허락. 설치가 아니면 null 이고, 그러면 다 깔린 우분투만 켜고 디스크를 바꾸는 코드에 닿지 않는다
     * @param restart 켜라고 한 이가 없다: 우분투가 다시 시작했다
     */
    private record Wish(int memMb, boolean chosen, VmDisks.Permit permit, boolean restart) { }

    /** @return 이 까닭으로 멈춘 것이 꺼진 것인지 죽은 것인지 */
    private static State ended(VmWhy why) {
        if (why == null) return State.OFF;
        return switch (why.kind()) {
            case FORCED, GUEST_OFF, RESTARTING, START, METERED -> State.OFF;
            default -> State.DIED;
        };
    }

    /**
     * 한때의 상태와 그때까지 우분투가 알린 것.
     *
     * @param status 상태
     * @param events {@link #events}
     */
    record Seen(VmStatus status, Map<String, String> events) { }

    /** @return 지금. 둘을 따로 읽으면 그 사이 다시 켜진 우분투의 사건이 앞 상태에 붙는다 */
    synchronized Seen seen() { return new Seen(status(), events()); }

    /** 켜진 가상 머신 하나와 거기서 온 표시들. 칸은 모두 {@link VmEngine} 의 잠금으로 지킨다 */
    private final class Run implements Hypervisor.Events {
        final VmSpec spec;
        final long bootBy = now() + times.boot;
        Hypervisor.Machine machine;
        Control control;
        boolean stopped, panic, late, powerOffSent, low, unpaid, kill, unusable, blind;
        int reason;
        long lowMb;
        /** 우분투에 마지막으로 보낸 때의 {@link VmPhone#clock} */
        long clock;
        /** 시계를 보내는 중 */
        boolean clocking;
        /** 보낸 시계의 답을 듣지 못했다 */
        boolean clockDue;
        /** 이때까지 꺼지지 않으면 끊는다. 끄는 중이 아니면 0 */
        long offBy;
        /** 앱이 보는 사건({@link #SHOWN})의 마지막 것 */
        final Map<String, String> events = new LinkedHashMap<>();
        /** 우분투의 스왑을 담은 것. 붙기 전이거나 끊겼으면 null */
        SwapHost.Held swap;
        /** 스왑을 붙이기 시작했다. 한 번만 한다 */
        boolean swapAsked;
        /** 스왑이 붙지 못했다 */
        boolean swapFailed;
        /** 폰의 메모리가 모자라 더 담지 않는다고 적어 두었다 */
        boolean swapFull;
        /** 폰의 zram 으로 보내는 빠르기, 지금 정한 값, 적어 둔 가장 많은 양. vm-guard 만 만진다 */
        final SwapSender sender = new SwapSender();
        int sendAfter = -1, outPeak;
        /** 담아 둔 것을 잃었다 */
        boolean swapLost;
        /** 켜기 바로 전에 폰이 붙잡고 있던 메모리 ({@link VmPhone#pinnedMb}), 모르면 -1. 그리고 선을 넘었을 때의 늘어난 양 */
        long pinnedBefore, pinnedMb;
        /** 잇달아 선을 넘은 것을 본 번과, 기록에 적은 가장 큰 늘어난 양 */
        int pinnedLooks;
        long pinnedPeak;
        /** 붙잡힌 메모리와 몫들을 마지막으로 본 때. vm-guard 만 만진다 */
        long lookedAt;
        /** 몫들을 적었을 때의 남은 메모리와 드라이버가 쥔 것 (MB) */
        long lowSaid = Long.MAX_VALUE, poolSaid;
        /** 디스크의 우분투가 답한 적이 있다. 제어가 끊겨도 남는다: 우분투는 꺼지기 전에 initrd 로 돌아가지 않는다 */
        boolean ubuntu;
        /** 마지막으로 본 폰에 남은 메모리 (MB) 와 늘어난 붙잡힌 메모리, 돈이 드는 네트워크로 받는 중인지. vm-guard 만 만진다 */
        long available = Long.MAX_VALUE, pinnedNow;
        boolean unpaidNow;
        /** 메모리를 지키는 일 가운데 지금 안 되는 것과 안 되기 시작한 때. vm-guard 만 만진다 */
        final Map<String, Long> blindSince = new HashMap<>();
        /** 적어 둔 뜻밖의 예외 ({@link VmEngine#odd}) */
        final Set<String> odd = new HashSet<>();

        /** 폰이 위험해 우분투의 서비스를 기다리지 않고 끈다 */
        boolean urgent() { return low || pinnedMb != 0; }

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
        @Override public void event(String name, JSONObject event) {
            if (!SHOWN.contains(name)) return;
            try {
                synchronized (VmEngine.this) {
                    if (event.toString().equals(run.events.put(name, event.toString()))) return;
                    if (name.equals("boot")) sayDisk(event);
                    if (name.equals("oom")) log.say("Ubuntu ran out of memory and ended a program: " + event.optString("last") + " (" + event.optInt("killed") + " since it started)");
                    if (name.equals("swap")) log.say("swap on the phone's memory: " + event);
                    changed.run();
                }
            } catch (RuntimeException e) {
                odd(run, "event " + name, e);
            }
        }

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
                run != null && run.control != null, phone.limitMb(), runs, ubuntu(), before, lessMb, disk(), swap(), ended());
    }

    private VmStatus.Swap swap() {
        if (run == null) {
            SwapPlan.Choice c = files.swap();
            int mb = SwapPlan.swapMb(phone.limitMb(), c, phone.pageBytes());
            return mb == 0 ? unused(c) : new VmStatus.Swap(VmStatus.Swap.Now.WAITING, mb, 0);
        }
        int mb = run.spec.swapMb();
        if (mb == 0) return unused(files.swap());
        String told = state(run.events.get("swap"));
        if (run.swapFailed || told.equals("failed")) return new VmStatus.Swap(VmStatus.Swap.Now.FAILED, mb, 0);
        if (run.swap == null || !told.equals("on")) return new VmStatus.Swap(VmStatus.Swap.Now.WAITING, mb, 0);
        SwapHost.Look l = run.swap.look();
        return new VmStatus.Swap(l.full() ? VmStatus.Swap.Now.FULL : VmStatus.Swap.Now.ON, mb, l.mb());
    }

    private VmStatus.Swap unused(SwapPlan.Choice c) {
        return new VmStatus.Swap(c == SwapPlan.Choice.OFF ? VmStatus.Swap.Now.OFF : phone.pageBytes() != SwapPlan.PAGE_BYTES ? VmStatus.Swap.Now.UNABLE : VmStatus.Swap.Now.NEEDLESS, 0, 0);
    }

    /** @return 사건의 {@code state}. 사건이 없거나 읽지 못하면 빈 글 */
    private static String state(String event) {
        if (event == null) return "";
        try {
            return new JSONObject(event).optString("state");
        } catch (JSONException e) {
            return "";
        }
    }

    /**
     * 폰의 램을 스왑으로 쓸지 고른다. 다음에 켤 때부터 듣는다.
     *
     * @param c 고른 것
     * @throws IOException 적지 못함
     */
    void swap(SwapPlan.Choice c) throws IOException {
        files.swap(c);
        synchronized (this) {
            changed.run();
        }
    }

    private VmStatus.Disk disk() {
        String boot = run == null ? null : run.events.get("boot");
        if (boot == null) return VmStatus.Disk.FINE;
        try {
            JSONObject o = new JSONObject(boot);
            return switch (o.optString("state")) {
                case "checking", "repairing" -> VmStatus.Disk.CHECKING;
                case "failed" -> VmStatus.Disk.BROKEN;
                default -> "repaired".equals(o.optString("system")) || "repaired".equals(o.optString("home")) ? VmStatus.Disk.REPAIRED : VmStatus.Disk.FINE;
            };
        } catch (JSONException e) {
            return VmStatus.Disk.FINE;
        }
    }

    private VmStatus.Ended ended() {
        String oom = run == null ? null : run.events.get("oom");
        if (oom == null) return VmStatus.Ended.NONE;
        try {
            JSONObject o = new JSONObject(oom);
            return new VmStatus.Ended(o.optInt("killed"), o.optString("last"));
        } catch (JSONException e) {
            return VmStatus.Ended.NONE;
        }
    }

    private void sayDisk(JSONObject boot) {
        StringBuilder b = new StringBuilder("disk check:");
        for (String k : new String[] {"state", "disk", "system", "home", "error"}) if (boot.has(k)) b.append(' ').append(k).append('=').append(boot.optString(k));
        log.say(b.toString());
    }

    private Ubuntu ubuntu() {
        if (run == null || !run.ubuntu) return Ubuntu.ABSENT;
        return installed(run.events.get("install")) ? Ubuntu.INSTALLED : Ubuntu.RUNNING;
    }

    /** 우분투가 켤 때마다 한 번 하는 말이다 (vm/system/README.md 의 {@code install}) */
    private static boolean installed(String install) { return state(install).equals("done"); }

    /** @return 도는 우분투가 알린 것: 사건의 이름과 그 JSON. 연결이 잠깐 끊겨도 남고, 꺼지면 빈다 */
    synchronized Map<String, String> events() { return run == null ? Map.of() : new LinkedHashMap<>(run.events); }

    private void set(State now, VmWhy because) {
        state = now;
        why = because;
        changed.run();
    }

    /**
     * 켠다. 이미 켜져 있거나 켜는 중이면 아무 일 없고, 끄는 중이면 다 꺼진 뒤에 켠다. 안 되면 상태와 까닭으로 알린다.
     *
     * @param memMb 메모리 (MB). 0 이면 {@link #roomMb}
     */
    synchronized void start(int memMb) { start(new Wish(memMb == 0 ? roomMb() : memMb, memMb != 0, null, false)); }

    /** 고르지 않았을 때의 크기. 도는 중에 폰이 잇달아 다시 켜졌으면 줄여 둔 것이다 */
    private int usualMb() {
        return lessMb == 0 ? DEFAULT_MB : Math.min(DEFAULT_MB, lessMb);
    }

    /** 데스크탑의 크기: 데스크탑 전용 모드가 다른 앱을 껐으면 비운 만큼 늘린다. 줄여 둔 동안에는 늘리지 않는다 */
    private int roomMb() {
        if (lessMb != 0 || !phone.cleared()) return usualMb();
        Room room = Room.of(phone.limitMb(), phone.availableMb(), true);
        Log.i(TAG, "다른 앱을 끈 폰: 가상 머신 " + room.vmMb() + "MB, 그 밖에 " + room.otherMb() + "MB");
        return room.vmMb();
    }

    /**
     * 우분투를 깔려고 켠다. {@link #start(int)} 와 같되, 켜기 바로 전에 허락받은 디스크를 만든다. 이미 켜져 있으면 허락은 쓰이지 않는다.
     *
     * @param p 이 설치의 허락
     */
    synchronized void install(VmDisks.Permit p) { start(new Wish(usualMb(), false, p, false)); }

    private void start(Wish w) {
        if (state == State.STOPPING) {
            if (again == null || w.permit != null) again = w;   // 기다리는 설치를 보통의 켜기가 밀어내지 않는다
        } else if (state == State.OFF || state == State.DIED) begin(w);
    }

    private void begin(Wish w) {
        stopAsked = forceAsked = false;
        hurryAt = 0;
        again = null;
        runs++;
        VmWhy no = held ? VmWhy.of(VmWhy.Kind.UPDATING) : w.permit == null && !files.installed() ? VmWhy.of(VmWhy.Kind.UNFINISHED) : null;
        if (no != null) {
            set(State.OFF, no);
            return;
        }
        set(State.STARTING, null);
        Thread t = new Thread(() -> life(w), "vm-life");
        t.start();
    }

    /**
     * 켜라는 말을 거절하기 시작하거나 그만둔다. 켜는 길이 모두 여기를 지나므로 누가 켜든 막힌다. 켜져 있는 것은 그대로 둔다.
     *
     * @param on 거절할지
     */
    synchronized void hold(boolean on) {
        held = on;
        if (!on && why != null && why.kind() == VmWhy.Kind.UPDATING) set(state, files.lastCut());
    }

    /**
     * 끈다. 우분투에 끄라고 하고, 다 꺼지지 않으면 끊는다.
     *
     * @param force 묻지 않고 바로 끊을지. 쓰던 파일이 상할 수 있다
     */
    synchronized void stop(boolean force) {
        again = null;
        if (state == State.OFF || state == State.DIED) return;
        stopAsked = true;
        forceAsked |= force;
        if (run != null && run.offBy == 0) run.offBy = now() + times.powerOff;
        if (state != State.STOPPING) set(State.STOPPING, null);
        notifyAll();
    }

    /**
     * 폰이 꺼지거나 다시 켜진다. 우분투를 끄되 {@link Times#phoneOff} 안에 꺼지지 않으면 서비스를 기다리지 말고 디스크만 맞추게 한다. 기다리지 않고
     * 돌아온다.
     */
    synchronized void phoneOff() {
        if (state == State.OFF || state == State.DIED) return;
        try {
            files.markPhoneOff();
        } catch (IOException e) {
            Log.w(TAG, "폰이 꺼지는 것을 적지 못함", e);
        }
        log.say("the phone is turning off");
        hurryAt = now() + times.phoneOff;
        stop(false);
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

    private void life(Wish w) {
        State end;
        VmWhy because;
        Wish reboot = null;
        try {
            if (w.permit == null) files.fits();   // 설치는 무엇을 새로 만드는지 아는 renew 가 본다
            Run r = launch(prepare(w.memMb), w);
            if (r == null) {
                end = State.OFF;
                because = null;
            } else {
                because = untilStopped(r);
                if (restarts(r, because)) {
                    if (files.restartingAgain(phone.upMs())) because = VmWhy.of(VmWhy.Kind.RESTARTING, VmFiles.AGAIN_WINDOW_MS / 60_000);
                    else reboot = new Wish(w.memMb, false, null, true);
                }
                synchronized (this) {
                    roomBy = now() + times.room;
                    before = because != null && because.kind().cut ? because : null;
                    end = stopAsked ? State.OFF : ended(because);
                }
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
        log.say(reboot != null ? "Ubuntu is restarting" : "off" + (because == null ? "" : ": " + because));
        log.close();
        link(linked::off);
        synchronized (this) {
            run = null;
            Wish next = again;
            if (reboot != null && !stopAsked) {   // 그새 끄라고 했으면 켜지 않는다
                begin(reboot);   // 꺼졌다고 알리지 않는다: 듣는 쪽이 켜는 중으로 바로 넘어간다
                return;
            }
            set(end, because);
            if (next != null) begin(next);
        }
    }

    /** 디스크의 우분투가 다시 시작하려고 멈췄다. 우분투가 답하는 것은 부팅의 앞쪽이라 이것만으로는 부팅이 끝났는지 모른다: 되풀이는 {@link VmFiles#restartingAgain} 이 막는다 */
    private static boolean restarts(Run r, VmWhy why) { return r.reason == REBOOT && r.ubuntu && why != null && why.kind() == VmWhy.Kind.GUEST_OFF; }

    /** 켜도 되는지 살피고 파일을 갖춘다 */
    private VmSpec prepare(int memMb) throws IOException {
        VmWhy no = phone.refusal();
        if (no != null) throw no.refused();
        int limit = phone.limitMb();
        if (memMb < MIN_MB || memMb > limit) throw VmWhy.of(VmWhy.Kind.SIZE, memMb, MIN_MB, limit).refused();
        List<String> missing = files.missing();
        if (!missing.isEmpty()) throw VmWhy.of(VmWhy.Kind.MISSING, String.join(", ", missing)).refused();
        if (files.crashingAgain(phone.upMs())) throw VmWhy.of(VmWhy.Kind.CRASHING, VmFiles.AGAIN_WINDOW_MS / 60_000).refused();
        long free = phone.freeMb(files.dir());
        if (free < STORAGE_MB) throw VmWhy.of(VmWhy.Kind.STORAGE, free, STORAGE_MB).refused();
        files.unpack();
        return new VmSpec(files.kernel(), files.initrd(), files.disks(), memMb, SwapPlan.swapMb(limit, files.swap(), phone.pageBytes()), Math.max(1, Math.min(DEFAULT_CPUS, phone.cores() - PHONE_CPUS)), true, phone.lang(), TimeZone.getDefault().getID());
    }

    /**
     * 앞 가상 머신이 멈춘 것을 보지 못했다: 디스크를 놓을 때까지 기다린다. 끄라고 하면 놓지 않았어도 돌아온다.
     *
     * @param over 도는 것이 없다고 이미 들었다. 디스크를 물어볼 수 없는 폰이면 그 말을 믿는다
     */
    private void waitForDisks(boolean over) throws IOException {
        if (files.rebooted(phone.boots(), phone.upMs())) return;
        long by = now() + times.disk;
        for (File disk : files.disks()) {
            if (!disk.exists()) continue;   // 설치가 아직 만들지 않았다
            for (VmPhone.Held held; (held = phone.held(disk)) != VmPhone.Held.NO; ) {
                if (over && held == VmPhone.Held.UNKNOWN) break;
                synchronized (this) {
                    if (stopAsked) return;
                    if (now() > by) throw VmWhy.of(held == VmPhone.Held.YES ? VmWhy.Kind.DISK_BUSY : VmWhy.Kind.DISK_UNSURE).refused();
                    pause(times.dial);
                }
            }
        }
    }

    /**
     * 남은 메모리를 본다. 앞 가상 머신은 끝났어도 폰이 그 메모리를 다 거두기까지 조금 걸린다: 우분투가 다시 시작했거나 누가 껐다 곧바로 켰으면
     * 돌아올 때까지 본다. 멈춘 지 오래면 기다리지 않는다: 다른 앱이 쓰는 것이라 기다려도 오지 않는다.
     *
     * @return 마지막에 본 남은 메모리 (MB). 한도가 지났거나 끄라고 했으면 needMb 보다 적을 수 있다
     */
    private long waitForMemory(int needMb) {
        while (true) {
            long available = phone.availableMb();
            synchronized (this) {
                if (available >= needMb || stopAsked || now() > roomBy) return available;
                pause(times.dial);
            }
        }
    }

    /**
     * 켜기에 모자라다: 폰의 쉬는 앱을 정리해 달라고 하고, 자리가 나거나 다 했다고 할 때까지 본다.
     *
     * @return 마지막에 본 남은 메모리 (MB). 끄라고 했으면 바로 돌아온다
     */
    private long makeRoom(int needMb, long had) {
        if (!askRoom(had)) return had;
        long by = now() + times.makeRoom;
        while (true) {
            boolean over;
            synchronized (this) {
                over = !roomDue || stopAsked || now() > by;   // 먼저 보고 읽는다: 답이 온 뒤의 값으로 정한다
            }
            long available = phone.availableMb();
            if (available >= needMb || over) {
                log.say("room for Ubuntu: " + had + " MB was left on the phone, now " + available + " MB, " + needMb + " MB needed");
                return available;
            }
            synchronized (this) {
                if (roomDue && !stopAsked) pause(times.dial);
            }
        }
    }

    /** @return 부탁했다. 정리할 쪽이 없으면 거짓 */
    private boolean askRoom(long available) {
        synchronized (this) {
            room.asked(now());
            roomDue = true;
        }
        if (phone.makeRoom()) {
            Log.i(TAG, "폰에 " + available + "MB 남음: 쉬는 앱을 정리해 달라고 함");
            return true;
        }
        synchronized (this) {
            roomDue = false;
        }
        return false;
    }

    /**
     * 쉬는 앱을 정리했다 ({@link VmPhone#makeRoom} 의 답).
     *
     * @param gainedMb 는 메모리 (MB). 정리하지 못했으면 음수
     */
    void roomMade(int gainedMb) {
        log.say(gainedMb == RoomAsk.NOT_YET ? "idle apps on the phone were closed less than a minute ago" : gainedMb < 0 ? "could not close idle apps on the phone" : "closed idle apps on the phone: " + gainedMb + " MB more");
        synchronized (this) {
            roomDue = false;
            room.answered(gainedMb);
            notifyAll();
        }
    }

    /** @return 켜진 것. 켜기 전에 끄라고 했으면 null */
    private Run launch(VmSpec spec, Wish w) throws IOException {
        Run r;
        try {
            r = boot(spec, false, w, w.permit);
        } catch (VmWhy.Refused e) {
            throw e;
        } catch (IOException e) {
            // 네트워크는 안드로이드의 다른 서비스가 만들어 주는 것이라 그것만 안 될 수 있다. 우분투는 네트워크 없이도 쓴다
            Log.w(TAG, "네트워크를 달고 켜지 못해 없이 켬", e);
            log.say("could not start with a network, trying without: " + e);
            try {
                r = boot(spec.offline(), true, w, null);   // 디스크는 앞에서 이미 만들었다
            } catch (IOException | RuntimeException failed) {
                forget();
                throw failed;
            }
            if (r == null) forget();
        }
        if (r == null) return null;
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

    /** 도는 것이 없다고 들은 채 끝났다: 디스크를 쥔 것이 없으면 켰다는 표시를 지운다 */
    private void forget() throws IOException {
        if (files.disks().stream().noneMatch(d -> phone.held(d) == VmPhone.Held.YES)) files.unmark();
    }

    /**
     * 켠다. {@link Hypervisor#start} 를 부르는 곳은 여기 하나다. 앞의 것이 멈춘 것을 보지 못했으면 디스크를 놓은 것을 본 뒤에만 켠다.
     *
     * @param over   {@link #waitForDisks}
     * @param w      켜라는 말
     * @param permit 디스크를 만들 허락. 만들지 않으면 null
     * @return 켜진 것. 켜기 전에 끄라고 했으면 null 이고 표시는 있던 대로다
     */
    private Run boot(VmSpec spec, boolean over, Wish w, VmDisks.Permit permit) throws IOException {
        if (files.markedOn()) waitForDisks(over);
        int need = spec.memMb() + SPARE_MB;
        long available = waitForMemory(need);
        if (available < need) available = makeRoom(need, available);
        synchronized (this) {
            if (stopAsked) return null;
        }
        PhoneMemory shares = phone.memory();
        long missing = need - available - shares.countedMb();
        if (missing > 0) {
            log.say("not started: " + shares.english());
            throw VmWhy.of(VmWhy.Kind.MEMORY, available, missing).refused();
        }
        if (!over) {   // 켜지 못한 것은 앞 기록의 끝에 적는다: 몇 번 눌러 보는 사이 꺼진 까닭이 밀려나지 않게
            log.begin();
            VmWhy cut = before;
            if (cut != null) log.say("the last run did not shut down properly: " + cut);
            log.say("memory before the start: " + shares.english());
        }
        // 디스크를 쥔 것이 없다고 본 바로 뒤이고, 켜지 못할 까닭도 다 본 뒤다: 여기까지 오지 못하면 쓰던 우분투는 그대로다
        if (permit != null) try {
            files.renewDisks(permit);
        } catch (VmWhy.Refused e) {
            throw e;
        } catch (IOException e) {
            throw new VmWhy.Refused(VmWhy.of(VmWhy.Kind.DISK_NEW), e);   // 네트워크 탓이 아니다: 네트워크 없이 다시 켜 볼 일이 아니다
        }
        files.markOn(spec.memMb(), w.chosen, !over && !w.restart, phone.boots(), phone.upMs());
        if (w.chosen) synchronized (this) {
            lessMb = 0;
        }
        Run r = new Run(spec);
        r.pinnedBefore = phone.pinnedMb();
        if (spec.swapMb() != 0) log.say(r.pinnedBefore < 0 ? "pinned memory: not watched, the phone doesn't tell" : "pinned memory before the start: " + r.pinnedBefore + " MB on the whole phone");
        try {
            r.machine = hypervisor.start(spec, r);
        } catch (Hypervisor.Left e) {
            Log.e(TAG, "켜다 만 것이 남음", e);
            log.say("started but unusable: " + e);
            r.machine = e.machine;
            r.kill = r.unusable = true;
        }
        return r;
    }

    /** 우분투에 붙고, 끊기면 다시 붙고, 끄라고 하면 전한다. 멈출 때까지 */
    private VmWhy untilStopped(Run r) {
        while (true) {
            boolean powerOff;
            synchronized (this) {
                if (r.stopped) break;
                powerOff = (stopAsked || r.urgent() || r.unpaid || r.blind) && r.control != null && !r.powerOffSent;
                // 바로 끊으라고 했으면 지킴이가 끊기를 기다린다: 여기가 먼저 깨어도 우분투에 말하지 않는다
                if (r.kill || forceAsked || !powerOff && (r.control != null || r.powerOffSent)) {
                    pause(times.guard);
                    continue;
                }
                if (powerOff) r.powerOffSent = true;
            }
            try {
                if (powerOff) powerOff(r);
                else dial(r);
            } catch (RuntimeException e) {
                // 끊긴 것과 같이 다시 해 본다. 끝내 안 되면 부팅과 끄기의 한도가 끊는다 (guard)
                odd(r, "control", e);
                synchronized (this) {
                    r.powerOffSent = false;
                    if (!r.stopped) pause(state == State.UP ? times.relink : times.dial);
                }
            }
        }
        VmWhy why = because(r);
        Control last;
        synchronized (this) {
            last = r.control;   // 멈추면 연결도 끊겨 듣는 스레드가 이 칸을 비운다: 살핀 것을 닫는다
        }
        try {
            if (last != null) last.wire.close();
            r.machine.release();
            // 물어볼 곳이 없어졌으면 표시를 남긴다: 다음에 켤 때 디스크를 놓았는지 먼저 본다
            if (r.reason != SERVICE_DIED) files.markOff(why, restarts(r, why));
        } catch (IOException e) {
            Log.w(TAG, "꺼진 뒤를 치우지 못함", e);
        }
        return why;
    }

    private void powerOff(Run r) {
        RelayControl wire;
        boolean force;
        synchronized (this) {
            force = r.urgent();
            if (r.control == null) {
                r.powerOffSent = false;
                return;
            }
            wire = r.control.wire;
        }
        try {
            log.say("asking Ubuntu to power off");
            wire.powerOff(force, times.powerOffAnswer);
        } catch (IOException e) {
            // 끊겼으면 다시 걸어 한 번 더 말한다. 답이 늦을 뿐이면 두 번 말해도 하나로 친다
            Log.w(TAG, "끄라는 말에 답이 없음", e);
            synchronized (this) {
                r.powerOffSent = false;
                pause(times.dial);
            }
        }
    }

    /** 정상 끄기를 이미 시켰는데 메모리가 모자라다: 서비스를 기다리지 말고 디스크만 맞추고 끄라고 다시 말한다. 앞 말의 답을 기다리는 스레드와 따로 */
    private void hurry(RelayControl wire) {
        new Thread(() -> {
            try {
                log.say("asking Ubuntu to power off without waiting for services");
                wire.powerOff(true, times.low);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "서둘러 끄라는 말에 답이 없음", e);
            }
        }, "vm-hurry").start();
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
            r.ubuntu |= c.wire.inUbuntu();
            r.clocking = true;
            if (r.ubuntu && r.spec.swapMb() != 0 && !r.swapAsked) {
                r.swapAsked = true;
                new Thread(() -> swap(r), "vm-swap").start();
            }
            changed.run();
        }
        // 가상 머신에는 시계가 없어 부팅한 우분투의 날짜는 엉뚱하다. 켜졌다고 하기 전에 맞춘다: 켜지자마자 도는 apt 와 https 가 날짜를 본다
        setClock(r, c.wire);
        synchronized (this) {
            if (state == State.STARTING) set(State.UP, null);
        }
        if (c.wire.sameProtocol()) link(() -> linked.on(r.machine, c.wire));
    }

    // ================= 스왑 (vm-swap) =================

    /**
     * 우분투의 스왑을 폰의 램에 담는다. 디스크의 우분투가 답한 뒤에 부른다: 게스트의 모듈은 initrd 에서부터 듣고 있다. 아직 듣지 않는 게스트에 걸면
     * 다른 연결까지 몇 초 막힌다.
     * <p>
     * 붙지 못하면 우분투는 스왑 없이 돈다. 붙은 뒤에 끊기면 맡긴 것을 돌려줄 수 없다: 우분투의 프로그램들은 오류를 받고 하나씩 죽는다. 그대로 두지 않고
     * 까닭을 말하며 끈다.
     */
    private void swap(Run r) {
        SwapHost.Held h = null;
        String why;
        try {
            h = swaps.open(r.machine.window(), r.spec.windowBytes(), r.spec.swapMb());
            allow(r, h);
            synchronized (this) {
                r.swap = h;
            }
            long by = now() + times.swapBy;
            while (true) {
                why = serve(r, h);
                synchronized (this) {
                    if (h.look().joined() || r.stopped || now() > by) break;
                    Log.w(TAG, "스왑이 붙지 않아 다시 검: " + why);
                    long next = now() + times.swapRedial;
                    while (!r.stopped && now() < next) pause(times.swapRedial);
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "스왑을 붙이지 못함", e);
            why = String.valueOf(e);
        }
        synchronized (this) {
            r.swap = null;
            if (h == null || !h.look().joined()) {
                r.swapFailed = true;
                if (!r.stopped) log.say("no swap on the phone's memory: " + why);
                changed.run();
            } else {
                // 가상 머신이 꺼지면 이음이 먼저 끊기고 멈췄다는 말이 뒤에 온다
                long by = now() + times.killed;
                while (why == null && !r.stopped && now() < by) pause(times.dial);
                if (!r.stopped) {
                    Log.e(TAG, "담아 둔 스왑을 잃음: " + why);
                    log.say("lost the memory held for Ubuntu: " + (why == null ? "disconnected" : why));
                    r.swapLost = r.kill = true;
                    notifyAll();
                }
            }
        }
        if (h != null) h.close();
    }

    /** 한 번 걸어 끝날 때까지. 걸지 못했으면 그 까닭 */
    private static String serve(Run r, SwapHost.Held h) {
        try (ParcelFileDescriptor guest = r.machine.socket(SwapPlan.PORT)) {
            return h.serve(guest);
        } catch (IOException e) {
            return String.valueOf(e);
        }
    }

    /** 얼마까지 담을지 정한다. 담은 것을 먼저 읽는다: 남은 메모리를 먼저 읽으면 그 사이에 맡긴 만큼 한도가 부푼다 */
    private long allow(Run r, SwapHost.Held h) {
        SwapHost.Look l = h.look();
        long available = phone.availableMb();
        h.limit(SwapPlan.allowMb(r.spec.swapMb(), l.mb(), l.outMb(), available, r.spec.memMb(), phone.appLimitMb()));
        return available;
    }

    /** 폰의 메모리를 볼 때마다: 얼마까지 담을지 다시 정한다 */
    private void watchSwap(Run r) {
        SwapHost.Held h;
        synchronized (this) {
            h = r.swap;
        }
        if (h != null) {
            if (r.blindSince.containsKey(AVAILABLE)) {   // 얼마나 남았는지 모르는 동안에는 담은 것에서 멈춘다
                h.limit(h.look().mb());
                return;
            }
            long available = allow(r, h);
            SwapHost.Look l = h.look();
            send(r, h, l, available);
            synchronized (this) {
                if (l.full() != r.swapFull) {
                    r.swapFull = l.full();
                    log.say((l.full() ? "holding no more memory for Ubuntu: " : "holding memory for Ubuntu again: ") + l.mb() + " MB held, " + l.outMb() + " MB of it compressed by the phone, " + available + " MB left on the phone");
                    changed.run();
                }
            }
        }
    }

    /** 담은 것을 폰의 zram 으로 보내는 빠르기를 정한다 */
    private void send(Run r, SwapHost.Held h, SwapHost.Look l, long available) {
        long left = phone.zramFreeMb();
        int after = r.sender.afterMs(l.mb(), l.outMb(), available, left, now());
        h.send(after);
        if ((after == SwapSender.OFF) != (r.sendAfter == SwapSender.OFF) && (r.sendAfter >= 0 || after == SwapSender.OFF))
            log.say(after == SwapSender.OFF ? "not asking the phone to compress more: " + l.outMb() + " MB compressed, " + left + " MB of swap space and " + available + " MB of memory left on the phone" : "asking the phone to compress again");
        r.sendAfter = after;
        if (l.outMb() >= r.outPeak + OUT_SAY_MB) {
            r.outPeak = l.outMb();
            log.say("compressed by the phone: " + l.outMb() + " MB of the " + l.mb() + " MB held, " + available + " MB left on the phone");
        }
    }

    /** 남은 메모리가 줄면 쉬는 앱을 정리해 달라고 하고, 몫들을 적는다 */
    private void watchRoom(Run r, long available, boolean second) {
        boolean ask;
        synchronized (this) {
            ask = !r.stopped && !r.urgent() && !stopAsked && room.due(available, now());
        }
        boolean low = available < SwapPlan.HURRY_MB && available <= r.lowSaid - LOW_SAY_MB;
        long pool = second ? phone.memory().gpuPoolMb() : -1;
        if (low || pool >= r.poolSaid + POOL_SAY_MB) {
            if (low) r.lowSaid = available;
            r.poolSaid = Math.max(r.poolSaid, pool);
            log.say("memory: " + shares(r));
        }
        if (ask && askRoom(available)) log.say("asking the phone to close idle apps: " + available + " MB left");
    }

    /** 지금 메모리를 누가 얼마나 쓰는지 영어 한 줄 */
    private String shares(Run r) {
        SwapHost.Held h;
        synchronized (this) {
            h = r.swap;
        }
        try {
            SwapHost.Look l = h == null ? null : h.look();
            return phone.memory().english() + (l == null ? "" : ", held for Ubuntu " + l.mb() + " MB, " + l.outMb() + " MB of it compressed");
        } catch (RuntimeException e) {
            odd(r, "memory shares", e);
            return "unknown";
        }
    }

    /** @return 켠 뒤로 폰이 붙잡은 메모리가 늘어난 양 (MB). 다른 앱이 붙잡은 것도 든다. 보지 않으면 0 */
    private long pinned(Run r) {
        if (r.spec.swapMb() == 0 || r.pinnedBefore < 0) return 0;
        long now = phone.pinnedMb();
        if (now < 0) throw new IllegalStateException("the phone no longer tells");   // 켤 때는 읽었다: 0 으로 치면 지키던 것이 말없이 멈춘다
        long grown = now - r.pinnedBefore;
        if (grown >= r.pinnedPeak + PINNED_SAY_MB) {
            r.pinnedPeak = grown;
            log.say("pinned memory: " + grown + " MB more than before the start");
        }
        return grown;
    }

    /** 붙이는 쪽이 어떻게 되든 우분투는 그대로 돈다 */
    private static void link(Runnable job) {
        try {
            job.run();
        } catch (RuntimeException e) {
            Log.e(TAG, "켜진 우분투에 붙이는 일이 잘못됨", e);
        }
    }

    /**
     * 우분투의 시계를 폰에 맞춘다. {@link Run#clocking} 을 켠 뒤에 부른다. 답을 듣지 못했으면 다음 차례에 또 보낸다: 막 깨어난
     * 우분투는 늦게 답할 수 있다. 안 된다고 답했으면 다시 보내도 같으므로 적어 두기만 한다.
     */
    private void setClock(Run r, RelayControl wire) {
        long clock = phone.clock();
        boolean due = false;
        try {
            if (wire.sameProtocol()) {
                long off = wire.setClock(times.clockAnswer);
                if (Math.abs(off) >= 1000) log.say("the clock in Ubuntu was off by " + off / 1000 + " s, set");
            }
        } catch (IOException e) {
            Log.w(TAG, "시계를 맞추지 못함", e);
            due = !(e instanceof RelayException);
        } catch (RuntimeException e) {
            odd(r, "clock", e);
            due = true;
        }
        synchronized (this) {
            r.clock = clock;
            r.clockDue = due;
            r.clocking = false;
        }
    }

    private VmWhy because(Run r) {
        synchronized (this) {
            Log.i(TAG, "꺼짐: 까닭 " + r.reason + ", 끊음 " + r.kill);
            if (r.unusable) return VmWhy.of(VmWhy.Kind.START);
            if (r.panic) return VmWhy.of(VmWhy.Kind.PANIC);
            if (r.swapLost) return VmWhy.of(VmWhy.Kind.SWAP_LOST);
            if (r.pinnedMb != 0) return VmWhy.of(VmWhy.Kind.PINNED, r.pinnedMb);
            if (r.low) return VmWhy.of(VmWhy.Kind.LOW_MEMORY, r.lowMb);
            if (r.blind) return VmWhy.of(VmWhy.Kind.BLIND);
            if (r.unpaid) return VmWhy.of(VmWhy.Kind.METERED);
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
     * <p>
     * 이 스레드에서 예외가 새면 프로세스가 죽고 우분투는 전원을 잃는다. 그래서 일마다 잡는다 ({@link #tried}). 메모리를 지키는 일이 {@link Times#blind} 넘게
     * 안 되면 까닭을 남기고 정상으로 끈다: 눈을 감은 채 돌면 폰이 멎을 수 있다.
     */
    private void guard(Run r) {
        for (boolean on = true; on; ) {
            try {
                on = look(r);
                r.blindSince.remove("guard");
            } catch (RuntimeException e) {
                odd(r, "guard", e);
                synchronized (this) {
                    r.blindSince.putIfAbsent("guard", now());
                    blind(r);
                    on = !r.stopped && !overdue(r);
                    if (on) pause(times.guardNear);
                }
            }
        }
        synchronized (this) {
            if (r.stopped) return;
        }
        log.say("cutting the power");
        cut(r);
    }

    /** 지킴이의 일 하나를 한다. 뜻밖의 예외가 나도 나머지 일은 한다 */
    private boolean tried(Run r, String what, Runnable job) {
        try {
            job.run();
            return true;
        } catch (RuntimeException e) {
            odd(r, what, e);
            return false;
        }
    }

    /** 메모리를 지키는 일 하나. {@link #tried} 와 같고, 언제부터 안 되는지 센다 */
    private boolean watched(Run r, String what, Runnable job) {
        boolean ok = tried(r, what, job);
        if (ok && r.blindSince.remove(what) != null) log.say("watching again: " + what);
        else if (!ok) r.blindSince.putIfAbsent(what, now());
        return ok;
    }

    /** 뜻밖의 예외를 기록과 문제 보고에 남긴다. 일마다 켜진 동안 한 번만: 1초마다 되풀이된다 */
    private void odd(Run r, String what, RuntimeException e) {
        synchronized (this) {
            if (!r.odd.add(what)) return;
        }
        Log.e(TAG, "뜻밖의 예외 (" + what + "): 잡고 계속함", e);
        StackTraceElement[] at = e.getStackTrace();
        log.say("internal error, carrying on (" + what + "): " + e + (at.length == 0 ? "" : " at " + at[0]));
        try {
            phone.caught(e);
        } catch (RuntimeException failed) {
            Log.w(TAG, "뜻밖의 예외를 적어 두지 못함", failed);
        }
    }

    /** 메모리를 너무 오래 지키지 못했으면 정상으로 끈다. 잠금을 쥔 채 부른다 */
    private void blind(Run r) {
        if (r.blind || r.urgent() || r.unpaid || stopAsked) return;
        for (Map.Entry<String, Long> e : r.blindSince.entrySet()) {
            if (now() - e.getValue() < times.blind) continue;
            r.blind = true;
            r.offBy = now() + times.powerOff;
            Log.e(TAG, "폰의 메모리를 지키지 못해 끔: " + e.getKey());
            log.say("could not watch the phone's memory for " + times.blind / 1000 + " s (" + e.getKey() + "), powering off");
            if (state != State.STOPPING) set(State.STOPPING, VmWhy.of(VmWhy.Kind.BLIND));
            notifyAll();
            return;
        }
    }

    /** 더 기다리지 않고 끊을 때가 됐는지. 잠금을 쥔 채 부른다 */
    private boolean overdue(Run r) {
        r.late = state == State.STARTING && now() > r.bootBy;
        return r.kill |= forceAsked || r.late || r.offBy != 0 && now() > r.offBy;
    }

    /** 폰이 자거나 시각이 바뀌어 우분투의 시계가 어긋났는지 */
    private boolean clockOff(Run r) {
        try {
            return Math.abs(phone.clock() - r.clock) > CLOCK_MS;
        } catch (RuntimeException e) {
            odd(r, "phone clock", e);
            return false;
        }
    }

    /**
     * 한 번 보고 다음까지 쉰다.
     *
     * @return 더 볼지. 멈췄거나 끊어야 하면 false
     */
    private boolean look(Run r) {
        boolean second = now() - r.lookedAt >= times.guard;
        watched(r, AVAILABLE, () -> r.available = phone.availableMb());
        long available = r.available;
        tried(r, "network", () -> r.unpaidNow = unpaid(r));
        watched(r, "swap limit", () -> watchSwap(r));
        tried(r, "room", () -> watchRoom(r, available, second));
        boolean looked = second && watched(r, "pinned memory", () -> r.pinnedNow = pinned(r));
        long pinned = r.pinnedNow;
        boolean unpaid = r.unpaidNow;
        if (second) r.lookedAt = now();
        synchronized (this) {
            if (r.stopped) return false;
            if (stopAsked && r.offBy == 0) r.offBy = now() + times.powerOff;   // 켜는 사이에 끄라고 했다
            if (!r.low && available < LOW_MB) {
                r.low = true;
                r.lowMb = available;
                r.offBy = now() + times.low;
                Log.w(TAG, "폰의 메모리가 " + available + "MB 라 끔");
                log.say("the phone has only " + available + " MB of memory left, powering off");
                log.say("memory at that moment: " + shares(r));
                if (state != State.STOPPING) set(State.STOPPING, VmWhy.of(VmWhy.Kind.LOW_MEMORY, available));
                if (r.powerOffSent && r.control != null) hurry(r.control.wire);
                notifyAll();
            }
            if (looked) r.pinnedLooks = pinned > SwapPlan.pinnedMostMb(r.spec.memMb(), r.spec.sharedBytes() >> 20) + SwapPlan.PINNED_OVER_MB ? r.pinnedLooks + 1 : 0;
            if (r.pinnedLooks >= SwapPlan.PINNED_LOOKS && !r.urgent()) {
                r.pinnedMb = pinned;
                r.offBy = now() + times.low;
                Log.e(TAG, "폰이 붙잡은 메모리가 " + pinned + "MB 늘어 끔");
                log.say("the phone has pinned " + pinned + " MB more, close to where phones freeze, powering off");
                if (state != State.STOPPING) set(State.STOPPING, VmWhy.of(VmWhy.Kind.PINNED, pinned));
                if (r.powerOffSent && r.control != null) hurry(r.control.wire);
                notifyAll();
            }
            if (unpaid && !r.unpaid && !r.urgent() && !stopAsked) {
                r.unpaid = true;
                r.offBy = now() + times.powerOff;
                Log.w(TAG, "까는 동안 허락받지 않은 모바일 데이터로 바뀌어 끔");
                log.say("the phone switched to a metered network while installing, powering off");
                set(State.STOPPING, VmWhy.of(VmWhy.Kind.METERED));
                notifyAll();
            }
            blind(r);
            if (hurryAt != 0 && now() > hurryAt && r.powerOffSent && r.control != null) {
                hurryAt = 0;
                hurry(r.control.wire);
            }
            // 폰의 시각을 바꿨거나, 폰이 자는 동안 우분투의 시계가 서 있었다. 방송을 듣지 않고 여기서 보면 둘을 한꺼번에 안다
            if (r.control != null && !r.clocking && (r.clockDue || clockOff(r))) {
                r.clocking = true;
                RelayControl wire = r.control.wire;
                new Thread(() -> setClock(r, wire), "vm-clock").start();
            }
            // 메모리가 모자란데 말할 길이 없으면 기다려도 얻는 것이 없다
            boolean hopeless = r.low && available < WORST_MB || r.urgent() && r.control == null && !r.powerOffSent;
            r.kill |= hopeless;
            if (overdue(r)) return false;
            pause(r.urgent() ? times.guardLow : available < SwapPlan.HURRY_MB || !r.blindSince.isEmpty() ? Math.min(times.guard, times.guardNear) : times.guard);
            return true;
        }
    }

    /**
     * 까는 동안 우분투가 받는 것이 허락 없이 돈이나 한도를 쓰는지. 앱의 화면 쪽 프로세스도 같은 것을 보지만({@code guest.AvfSetup}) 그쪽은 죽어 있을 수 있다.
     * AVF 에는 켜진 가상 머신의 네트워크만 막는 길이 없어 끈다. 다 깔린 뒤에는 보지 않는다: 무엇으로 쓰든 사람의 자유다.
     */
    private boolean unpaid(Run r) {
        String install;
        synchronized (this) {
            install = r.events.get("install");
        }
        if (install == null || installed(install)) return false;
        try {
            if (!InstallStep.of(new JSONObject(install)).downloads()) return false;
        } catch (JSONException e) {
            return false;
        }
        return files.mustNotPay() && phone.net() == Net.METERED;
    }

    /** 멈춤을 볼 때까지 끊는다. 끊는 부름은 다 꺼질 때까지 돌아오지 않을 수 있어 스레드를 따로 쓴다 */
    private void cut(Run r) {
        Thread kill = null;
        while (true) {
            if (kill == null || !kill.isAlive()) {
                kill = new Thread(() -> tried(r, "kill", r.machine::kill), "vm-kill");
                kill.start();
            }
            synchronized (this) {
                long by = now() + times.killed;
                while (!r.stopped && now() < by) pause(times.dial);
                if (r.stopped) return;
                if (why == null || why.kind() != VmWhy.Kind.STUCK) {
                    Log.e(TAG, "끊었는데 멈춘 것을 보지 못함");
                    log.say("cut the power, but the virtual machine has not stopped");
                    set(State.STOPPING, VmWhy.of(VmWhy.Kind.STUCK));
                }
            }
        }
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
