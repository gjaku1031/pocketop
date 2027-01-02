package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.InstallStep;
import io.github.gjaku1031.pocketop.vm.Net;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmDisks.Fresh;
import io.github.gjaku1031.pocketop.vm.VmDisks.Setup;
import io.github.gjaku1031.pocketop.vm.VmFacts;
import io.github.gjaku1031.pocketop.vm.VmInstall;
import io.github.gjaku1031.pocketop.vm.VmPort;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * avf 판의 {@link UbuntuSetup}: 가상 머신 안에 우분투와 데스크탑을 한 번에 깐다. 받고 푸는 것은 가상 머신 안의 우분투가 스스로 하고
 * (vm/system/README.md), 여기는 권한을 갖추고, 새 디스크를 바라고, 켜고, 진행을 보인다.
 * <p>
 * 어디까지 했는지는 디스크가 안다: 덜 끝났다는 표시({@link VmDisks#setup})가 있는 동안은 언제 다시 해도 남은 것부터 이어진다. 그래서 하는 일은
 * "새로 깔기"({@link Job#BASE})와 "마저 하기"(나머지) 둘뿐이고, 화면에는 모두 우분투 설치로 보인다.
 */
public final class AvfSetup extends NoSetup {
    private static final String TAG = "PocketopVm";
    /** 앱이 스스로 이어서 하는 횟수. 까는 동안 폰이 멎어 다시 켜지는 폰에서 끝없이 되풀이하지 않게 */
    private static final int MAX_TRIES = 3;
    /** 우분투를 다 깐 뒤에도 폰에 남아 있어야 할 자리 (바이트). 이보다 적으면 가상 머신이 켜지지 않는다 */
    private static final long SPARE = 1L << 30;

    /** 가상 머신을 켤 권한. adb 로만 받는다 */
    public interface Grants {
        /** @return 없는 것이 있으면 true */
        boolean missing();

        /** @return 지금 받을 길이 있으면 true: 무선 디버깅에 짝지었다 */
        boolean reachable();

        /**
         * 받는다. 뒷 스레드에서.
         *
         * @throws IOException 받지 못함. 까닭은 {@code ShownFailure} 의 글
         */
        void get() throws IOException;
    }

    /** 폰에 묻고 시키는 일 */
    interface Phone {
        /** 끝날 때까지 프로세스가 죽지 않게 한다 */
        void keepAlive();

        /** 메인 스레드에서 한다 */
        void main(Runnable r);

        /** @return 지금의 네트워크 */
        Net net();

        /** 가상 머신 쪽이 까닭을 알림으로 남겼으면 거둔다: 이제부터는 이쪽이 말한다 */
        void clearNotice();

        /** @return 폰에 남은 자리 (바이트) */
        long free();

        /** @return 빈 데를 두고 만든 파일이 폰에서 차지하는 자리 (바이트). 없는 파일이면 0 */
        long used(File f);

        /** @return 처음부터 까는 데 드는 것 */
        VmFacts.Size size();

        /** @return 이 폰에서 아예 안 되는 까닭. 아니면 null */
        String unable();

        /** @return 다른 가상 머신을 같이 켜면 안 되는 폰이면 true */
        boolean alone();

        /** @return 이 폰에서 우분투의 영상을 하드웨어로 풀 수 없는 까닭. 되면 null */
        String videoUnable();

        /** @return 설정의 영상 하드웨어 해독이 켜져 있으면 true */
        boolean videoWanted();

        /** @return 지금 데스크탑의 영상 해독을 말하는 글. 쓰지 않거나 답하지 않으면 null. 1초까지 기다린다 */
        String video();
    }

    private final Phone phone;
    private final VmDisks disks;
    private final VmPort vm;
    private final Grants grants;
    private final GuestWork work;
    private final Executor worker;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    /** 일이 시작되고 끝날 때마다 는다 ({@link #onGuestChanged}) */
    private final AtomicInteger changes = new AtomicInteger();
    private volatile GuestUsers users;
    private volatile boolean active, cancelled, finishedOk;
    private volatile Supplier<String> step = () -> "";
    private volatile long done, total;
    private volatile Walk walk;
    private volatile Supplier<String> error;
    private volatile GuestRun last;

    /**
     * 까는 것을 만든다. 앱의 모든 프로세스에서 불린다: 여기서 디스크를 만지거나 가상 머신을 부르지 않는다.
     *
     * @param app    앱
     * @param vm     가상 머신
     * @param grants 가상 머신을 켤 권한
     * @param video  지금 데스크탑의 영상 해독을 말하는 글. 쓰지 않으면 null 을 낸다
     */
    public AvfSetup(android.content.Context app, VmPort vm, Grants grants, Supplier<String> video) {
        this(new AndroidSetupPhone(app, video), io.github.gjaku1031.pocketop.vm.VmService.disks(app), vm, grants, GuestWork.PROCESS,
                r -> new Thread(r, "pocketop-ubuntu-setup").start());
    }

    AvfSetup(Phone phone, VmDisks disks, VmPort vm, Grants grants, GuestWork work, Executor worker) {
        this.phone = phone;
        this.disks = disks;
        this.vm = vm;
        this.grants = grants;
        this.work = work;
        this.worker = worker;
    }

    // ================= 화면이 읽는 것 =================

    @Override public boolean inVm() { return true; }

    @Override public Before before() {
        String no = phone.unable();
        if (no != null) return new Before(no, false);
        return grants.missing() && !grants.reachable() ? new Before(Texts.get(R.string.setup_pair_first), true) : null;
    }

    @Override public String caution() { return phone.alone() ? Texts.get(R.string.setup_alone) : null; }

    @Override public boolean running() { return active; }

    /** 우분투가 스스로 하는 일이라 언제든 끄고 이어서 할 수 있다 */
    @Override public boolean replaceStoppable() { return active && !cancelled; }

    @Override public Walk walk() { return walk; }

    @Override public InstallCut cut() {
        if (active || disks.setup() == null) return null;
        InstallStep r = disks.reached();
        return r == null ? new InstallCut(0, 0, null, InstallCut.Why.OTHER) : new InstallCut(r.step(), r.of(), r.doing(), switch (r.error()) {
            case "space" -> InstallCut.Why.SPACE;
            case "network", "held" -> InstallCut.Why.NETWORK;
            case "blocked" -> InstallCut.Why.BLOCKED;
            case "metered" -> InstallCut.Why.METERED;
            case VmInstall.STILL_ON -> InstallCut.Why.STILL_ON;
            default -> InstallCut.Why.OTHER;
        });
    }

    @Override public Job job() { return active || last != null || error != null ? Job.BASE : null; }

    @Override public String step() { return step.get(); }

    @Override public long done() { return done; }

    @Override public long total() { return total; }

    @Override public String progress() {
        long all = total;
        return step() + (all > 0 ? " · " + done * 100 / all + "%" : "");
    }

    @Override public String error() {
        Supplier<String> e = error;
        return e == null ? null : e.get();
    }

    @Override public boolean finishedOk() { return finishedOk; }

    /** 쓰던 우분투가 온전히 있는지. 무엇이 지워지는지는 {@link #plan} 이 답한다: 깔다 만 것의 홈에도 사람의 파일이 있다 */
    @Override public boolean replaces() {
        Setup s = disks.setup();
        return s == null ? disks.installed() : s.old();
    }

    @Override public void addListener(Listener l) { listeners.addIfAbsent(l); }

    @Override public void removeListener(Listener l) { listeners.remove(l); }

    @Override public Listener onGuestChanged(Runnable r) {
        AtomicInteger seen = new AtomicInteger(changes.get());
        return () -> {
            int now = changes.get();
            if (seen.getAndSet(now) != now) r.run();
        };
    }

    private void changed() { for (Listener l : listeners) l.onChanged(); }

    @Override public void setGuestUsers(GuestUsers u) { users = u; }

    @Override public void clearGuestUsers(GuestUsers u) { if (users == u) users = null; }

    // ================= 자리 =================

    @Override public long freeBytes() { return phone.free(); }

    /** 우분투의 디스크가 이미 차지한 만큼은 뺀다: 이어서 하면 거기 있는 것이고, 다시 깔면 비워진다 */
    @Override public long baseFree() { return SPARE + Math.max(0, phone.size().disk() - phone.used(disks.system())); }

    @Override public long desktopFree() { return baseFree(); }

    @Override public long baseDownload() { return phone.size().download(); }

    @Override public long desktopDownload(String language) { return baseDownload(); }

    @Override public GuestSize size() {
        long home = phone.used(disks.home());
        return new GuestSize(phone.used(disks.system()) + home, home, freeBytes());
    }

    // ================= 시작과 멈춤 =================

    @Override public boolean start(Job j, boolean keepHome) {
        GuestRun r = begin(j, keepHome);
        return r != null && r.refused() == null;
    }

    /** 바로 시작한다. 지워지는 것과 모바일 데이터는 부르는 쪽이 이미 물었다 */
    @Override public GuestRun begin(Job j, boolean keepHome) { return begin(j, keepHome, plan(j, keepHome)); }

    @Override public Plan plan(Job j, boolean keepHome) {
        Fresh f = wanted(j, keepHome);
        if (f == null) return new Plan(Loss.NONE, 0);
        Loss loss = disks.losesHome(f) ? Loss.HOME : disks.losesSystem(f) ? Loss.SYSTEM : Loss.NONE;
        return new Plan(loss, phone.net() == Net.METERED ? baseDownload() : 0);
    }

    @Override public synchronized GuestRun begin(Job j, boolean keepHome, Plan agreed) {
        if (active) return null;
        if (phone.unable() != null) return GuestRun.refused(phone::unable);
        if (j != Job.BASE && j != Job.REFRESH && j != Job.DESKTOP) return GuestRun.refused(() -> Texts.get(R.string.setup_not_here));
        Setup cut = disks.setup();
        Fresh f = wanted(j, keepHome);
        if (f == null && cut == null) return GuestRun.refused(() -> Texts.get(R.string.setup_already));
        Plan now = plan(j, keepHome);
        if (!agreed.covers(now)) {
            Log.w(TAG, "허락한 것과 달라 시작하지 않음: " + agreed + " → " + now);
            return GuestRun.refused(() -> Texts.get(R.string.ubuntu_plan_changed));
        }
        if (f == null) return keepOld();
        boolean metered = agreed.metered() > 0 || j != Job.BASE && cut != null && cut.metered();
        return launch(f, new Setup(metered, 0, false, replaces(), now.loss() != Loss.NONE));
    }

    /** @return 그 일이 새로 만들 디스크. 새로 깔 것이 없으면 null: 다 깔렸거나, 표시만 지우면 쓰던 우분투가 그대로 있다 */
    private Fresh wanted(Job j, boolean keepHome) {
        if (j == Job.BASE) return keepHome ? Fresh.SYSTEM : Fresh.ALL;
        Setup cut = disks.setup();
        if (cut == null) return disks.installed() ? null : Fresh.SYSTEM;
        if (cut.old()) return null;
        // 다시 깔다 끊긴 것을 마저 한다. 홈을 지우는 것은 사람이 그렇게 고른 바로 그 한 번에서만 한다
        return cut.replacing() ? Fresh.SYSTEM : Fresh.MISSING;
    }

    /** 디스크를 바꾸기 전에 끊긴 채로 남은 것: 가상 머신을 끄고 표시만 지운다. 받지도 지우지도 않는다 */
    private GuestRun keepOld() {
        if (!claim()) return null;
        said(() -> Texts.get(R.string.vm_stopping), 0, 0);
        GuestRun mine = last = new GuestRun();
        changes.incrementAndGet();
        worker.execute(() -> {
            boolean off = false;
            try {
                vm.powerOff();
                off = true;
                Setup cut = disks.setup();
                // 끄는 사이 켜는 쪽이 디스크를 바꾸기 시작했으면 쓰던 것이 아니다
                if (cut != null && !cut.old()) throw new ShownFailure(() -> Texts.get(R.string.ubuntu_plan_changed));
                disks.done();
                finishedOk = true;
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "쓰던 우분투로 돌아가지 못함", e);
                if (!off) stoppedBy(VmInstall.STILL_ON);
                error = e instanceof ShownFailure ? () -> FailureText.text(e) : () -> Texts.get(R.string.setup_still_on);
            }
            changes.incrementAndGet();
            if (finishedOk) users(GuestUsers::installed);
            Supplier<String> why = error;
            release(why == null ? null : why.get());
            mine.end(why, List.of());
            changed();
        });
        return mine;
    }

    @Override public GuestRun lastRun(Job j) { return last; }

    @Override public boolean cancelReplace() {
        if (!replaceStoppable()) return false;
        cancelled = true;
        return true;
    }

    @Override public String resume() {
        Setup cut = disks.setup();
        boolean stillOn = cut != null && stillOn();
        if (cut == null || cut.paused() && !stillOn) return null;
        // 끄지 못한 채로 끝났던 것은 사람이 멈춘 것이어도 다시 끈다: 그사이 폰을 다시 시작했으면 바로 꺼진 것으로 보인다
        if (stillOn || whyNot(cut) != 0) {
            if (!claim()) return null;
            // 앱만 죽었으면 가상 머신은 아직 깔고 있다. 멈췄다고 하기 전에 끈다. 끈 뒤에는 디스크도 더 바뀌지 않는다
            String gaveUp = giveUp();
            if (gaveUp != null) return gaveUp;
            cut = disks.setup();
            if (cut == null || cut.paused()) return null;
        }
        Log.i(TAG, "끊긴 설치를 이어서: " + cut);
        launch(Fresh.MISSING, new Setup(cut.metered(), cut.tries() + 1, false, false, false));
        return null;
    }

    private boolean stillOn() {
        InstallStep r = disks.reached();
        return r != null && r.error().equals(VmInstall.STILL_ON);
    }

    /** @return 끊긴 설치를 스스로 잇지 않을 까닭의 글. 이어도 되면 0 */
    private int whyNot(Setup cut) {
        if (cut.old()) return R.string.install_cut_before_swap;
        if (cut.replacing()) return R.string.setup_wipe_again;
        if (cut.tries() >= MAX_TRIES) return R.string.install_gave_up;
        return phone.net() == Net.METERED && !cut.metered() ? R.string.setup_metered : 0;
    }

    /** 자리를 잡은 채로 부른다. @return 잇지 않은 까닭. 끄는 사이 이어도 되게 됐으면 null */
    private String giveUp() {
        said(() -> Texts.get(R.string.vm_stopping), 0, 0);
        Supplier<String> text = null;
        try {
            vm.powerOff();
            Setup cut = disks.setup();
            int why = cut == null ? 0 : whyNot(cut);
            if (cut != null && (cancelled || cut.paused())) {   // 끄는 사이나 앞서 사람이 멈췄거나 안 되어 끝났다: 이어도 되게 됐어도 잇지 않는다
                stoppedBy(!cancelled && why == R.string.setup_metered ? "metered" : "");
                end(cut);
            }
            else if (why != 0) {
                stoppedBy(why == R.string.setup_metered ? "metered" : "");
                end(cut);
                text = () -> Texts.get(why);
                Log.w(TAG, "끊긴 설치를 잇지 않음: " + cut);
            }
        } catch (IOException | RuntimeException e) {
            // 표시는 그대로 둔다: 다음에 앱이 뜰 때 다시 끈다
            Log.e(TAG, "끊긴 설치의 가상 머신을 끄지 못함", e);
            stoppedBy(VmInstall.STILL_ON);
            text = () -> Texts.get(R.string.setup_still_on);
        }
        if (disks.installed()) users(GuestUsers::installed);   // 그사이 켜려다 거절된 데스크탑이 다시 해 보게
        error = text;
        changes.incrementAndGet();   // 끄는 동안은 도는 것으로 읽혔다
        release(text == null ? null : text.get());
        changed();
        return text == null ? null : Job.BASE.title() + ": " + text.get();
    }

    /** 안 된 채로 끝낸다. 쓰던 우분투를 아직 바꾸지 않았으면 그것을 그대로 쓴다 */
    private void end(Setup s) {
        try {
            if (s.old()) disks.done();
            else disks.write(s.stopped());
        } catch (IOException e) {
            Log.e(TAG, "끝난 설치를 적지 못함", e);
        }
    }

    /** 앱을 다시 깔거나 안드로이드가 거두어 권한이 없어졌으면 다시 받아 둔다 */
    @Override public void checksAfterStart() {
        if (active || !disks.installed() || !grants.missing() || !grants.reachable()) return;
        try {
            grants.get();
        } catch (IOException e) {
            Log.w(TAG, "없어진 권한을 다시 받지 못함", e);
        }
    }

    /** @return 자리를 잡았으면 true. 다른 일이 돌고 있으면 false */
    private synchronized boolean claim() {
        if (active) return false;
        phone.keepAlive();
        if (!work.take(Job.BASE.title)) return false;
        active = true;
        cancelled = finishedOk = false;
        error = null;
        return true;
    }

    /** @param failed 안 된 까닭. 됐거나 사람이 멈췄으면 null */
    private void release(String failed) {
        step = () -> "";
        done = total = 0;
        walk = null;
        active = false;
        if (failed != null) work.fail(Job.BASE.title(), failed);
        phone.clearNotice();
        work.free();
    }

    /**
     * @param f 새로 만들 디스크. 이 한 번의 허락이라 적어 두지 않고 손에서 손으로만 건넨다
     * @param s 적어 둘 것
     * @return 시작한 일. 다른 일이 돌고 있으면 null
     */
    private synchronized GuestRun launch(Fresh f, Setup s) {
        if (!claim()) return null;
        said(() -> Texts.get(R.string.setup_preparing), 0, 0);
        GuestRun mine = last = new GuestRun();
        changes.incrementAndGet();
        worker.execute(() -> run(f, s, mine));
        return mine;
    }

    private void said(Supplier<String> text, long done, long total) {
        step = text;
        this.done = done;
        this.total = total;
        changed();
    }

    private void run(Fresh f, Setup s, GuestRun mine) {
        boolean stopped = false, turningOff = false, stillOn = false;
        // 앞서 끄지 못한 가상 머신은 거기에 닿아 보기 전에는 아직 켜져 있는 것으로 안다: 그 전에 안 된 것이 그 까닭을 덮지 않게
        java.util.concurrent.atomic.AtomicBoolean maybeOn = new java.util.concurrent.atomic.AtomicBoolean(stillOn());
        try {
            long need = baseFree(), free = freeBytes();
            if (free < need) throw new VmInstall.Failed("space", () -> Texts.get(R.string.setup_space, (need - free + (1L << 20) - 1) >> 20));
            disks.write(s);   // 여기부터는 앱이 죽어도 이어진다. 권한을 받는 순간 안드로이드가 앱을 내릴 수도 있다
            if (grants.missing()) {
                said(() -> Texts.get(R.string.setup_granting), 0, 0);
                grants.get();
            }
            if (f != Fresh.MISSING) {
                stopped = true;
                users(GuestUsers::stop);
                turningOff = true;
                vm.powerOff();   // 켜져 있으면 켜라는 말이 아무 일도 하지 않아 새 디스크를 만들 틈이 없다
                turningOff = false;
                maybeOn.set(false);
                disks.reached(null);
            } else if (!maybeOn.get()) stoppedBy("");
            checkStop();
            vm.install(f, new VmInstall.Watch() {
                @Override public void said(InstallStep i) {
                    if (maybeOn.getAndSet(false)) stoppedBy("");   // 가상 머신이 답했다
                    went(i);
                    walk = i.of() > 0 ? new Walk(i.step(), i.of()) : null;
                    AvfSetup.this.said(i::text, i.done(), i.all());
                }

                @Override public IOException stop(InstallStep i) { return enough(s, i); }

                @Override public void joined() { AvfSetup.this.joined(s); }
            });
            disks.done();
            finishedOk = true;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "우분투를 깔지 못함", e);
            error = () -> FailureText.text(e);
            stillOn = turningOff || e instanceof VmInstall.StillOn;
            Setup left = disks.setup();   // 켜는 쪽이 디스크를 만들었으면 바뀌어 있다
            if (left != null) {
                String why = stillOn || maybeOn.get() ? VmInstall.STILL_ON : cancelled ? "" : VmInstall.error(e);
                // 우분투의 디스크는 빈 데를 두고 만든 파일이라, 폰이 차면 우분투에는 쓰지 못하는 디스크로 보인다
                stoppedBy(why.equals("disk-write") && freeBytes() < SPARE ? "space" : why);
                end(left);
            }
        }
        changes.incrementAndGet();
        if (stopped) users(GuestUsers::resume);
        if (finishedOk) users(GuestUsers::installed);
        Supplier<String> why = error;
        if (cancelled && !stillOn) error = null;   // 사람이 멈춘 것은 안 된 것이 아니다: 화면은 이어서 하기만 보인다
        release(error == null ? null : why.get());
        mine.end(why, List.of());   // 자리를 비운 뒤에: 기다리던 명령이 다음 일을 바로 할 수 있게
        changed();
    }

    /** 켜지 않고 돌던 것에 붙은 것은 잇는 횟수로 세지 않는다: 폰을 멎게 하는 것은 켜는 일이다 */
    private void joined(Setup s) {
        Setup now = disks.setup();
        if (now == null || s.tries() == 0) return;
        try {
            disks.write(new Setup(now.metered(), s.tries() - 1, now.paused(), now.old(), now.replacing()));
        } catch (IOException e) {
            Log.w(TAG, "잇는 횟수를 되돌리지 못함", e);
        }
    }

    /** 더 간 걸음만 적는다: 이어서 하면 앞 걸음부터 다시 말하고, 상한 꾸러미를 받으러 돌아가기도 한다 */
    private void went(InstallStep i) {
        InstallStep far = disks.reached();
        if (i.step() > (far == null ? 0 : far.step())) disks.reached(i.stopped(""));
    }

    /** 멈춘 까닭을 적는다. 간 걸음은 그대로 둔다 */
    private void stoppedBy(String why) {
        InstallStep far = disks.reached();
        disks.reached((far == null ? InstallStep.none() : far).stopped(why));
    }

    private void checkStop() throws IOException {
        if (cancelled) throw new ShownFailure(() -> Texts.get(R.string.install_stopped));
    }

    /** @return 여기서 그만둘 까닭. 이어 가면 null */
    private IOException enough(Setup s, InstallStep i) {
        if (cancelled) return new ShownFailure(() -> Texts.get(R.string.install_stopped));
        // 와이파이로 시작했는데 끊겨 모바일 데이터로 바뀌었다: 사람이 허락한 적이 없다
        return i.downloads() && !s.metered() && phone.net() == Net.METERED ? new VmInstall.Failed("metered", () -> Texts.get(R.string.setup_metered)) : null;
    }

    /** 게스트를 쓰는 화면에 알리고 다 할 때까지 기다린다. 메인 스레드가 답하지 않으면 5초 뒤에 이어 간다 */
    private void users(Consumer<GuestUsers> c) {
        GuestUsers u = users;
        if (u == null) return;
        CountDownLatch over = new CountDownLatch(1);
        phone.main(() -> {
            try {
                c.accept(u);
            } finally {
                over.countDown();
            }
        });
        try {
            if (!over.await(5, TimeUnit.SECONDS)) Log.w(TAG, "우분투를 쓰는 화면이 답하지 않음");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ================= 명령의 답 =================

    @Override public String debug(String command) {
        GuestState g = AvfGuest.state(disks);
        String state = Texts.get(active ? R.string.job_doing : g.stage1Interrupted() ? R.string.install_interrupted
                : g.installed ? R.string.setup_installed : R.string.install_missing);
        InstallCut cut = cut();
        if (cut == null) return "Ubuntu: " + state + (active ? " · " + progress() : error == null ? "" : " · " + error());
        if (!cut.stopped()) return "Ubuntu: " + cut.title() + " · " + cut.note() + " · " + cut.todo();
        StringBuilder b = new StringBuilder("Ubuntu: " + state);
        for (String s : new String[] {cut.reached(), error == null ? cut.reason() : error(), Texts.get(R.string.cut_todo_terminal)}) if (!s.isEmpty()) b.append(" · ").append(s);
        return b.toString();
    }

    /** 까닭이 사람이 고칠 것일 때만 설정에 붙인다 ({@link #videoDecodeNote}): 이 판에는 그런 것이 없다 */
    @Override public String videoDecode() {
        String no = phone.videoUnable();
        if (no != null) return Texts.get(R.string.capability_setting_unsupported, no);
        if (!phone.videoWanted()) return Texts.get(R.string.video_decode_off);
        if (!AvfGuest.state(disks).desktopUsable()) return Texts.get(R.string.video_decode_no_desktop);
        String now = phone.video();
        return now == null ? Texts.get(R.string.video_decode_ready) : now;
    }
}
