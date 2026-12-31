package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.InstallStep;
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

        /** @return 지금 네트워크가 쓰는 만큼 돈이나 한도가 드는 것이면 true */
        boolean metered();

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
    private volatile Supplier<String> error;
    private volatile GuestRun last;

    /**
     * 까는 것을 만든다. 앱의 모든 프로세스에서 불린다: 여기서 디스크를 만지거나 가상 머신을 부르지 않는다.
     *
     * @param app    앱
     * @param vm     가상 머신
     * @param grants 가상 머신을 켤 권한
     */
    public AvfSetup(android.content.Context app, VmPort vm, Grants grants) {
        this(new AndroidSetupPhone(app), io.github.gjaku1031.pocketop.vm.VmService.disks(app), vm, grants, GuestWork.PROCESS,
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

    @Override public Job job() { return last == null && error == null ? null : Job.BASE; }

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

    /** 깔다 만 것은 다시 깔아도 잃을 것이 없다. 홈만 남아 있는 것도 마찬가지다: 홈은 그대로 쓴다 */
    @Override public boolean replaces() {
        Setup s = disks.setup();
        return s == null ? disks.installed() : s.untouched();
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

    @Override public GuestRun begin(Job j, boolean keepHome) {
        Setup cut = disks.setup();
        return switch (j) {
            case BASE -> launch(new Setup(keepHome ? Fresh.SYSTEM : Fresh.ALL, phone.metered(), 0, false, replaces()));
            case REFRESH, DESKTOP -> cut != null ? launch(new Setup(cut.fresh(), cut.metered() || phone.metered(), 0, false, cut.old()))
                    : disks.installed() ? GuestRun.refused(() -> Texts.get(R.string.setup_already))
                    : launch(new Setup(Fresh.SYSTEM, phone.metered(), 0, false, false));
            default -> GuestRun.refused(() -> Texts.get(R.string.setup_not_here));
        };
    }

    @Override public GuestRun lastRun(Job j) { return last; }

    @Override public boolean cancelReplace() {
        if (!replaceStoppable()) return false;
        cancelled = true;
        return true;
    }

    @Override public String resume() {
        Setup cut = disks.setup();
        if (cut == null || cut.paused() || active) return null;
        if (cut.untouched()) return giveUp(cut, R.string.install_cut_before_swap);
        if (cut.tries() >= MAX_TRIES) return giveUp(cut, R.string.install_gave_up);
        if (phone.metered() && !cut.metered()) return giveUp(cut, R.string.setup_metered);
        Log.i(TAG, "끊긴 설치를 이어서: " + cut);
        launch(new Setup(cut.fresh(), cut.metered(), cut.tries() + 1, false, false));
        return null;
    }

    private String giveUp(Setup cut, int why) {
        error = () -> Texts.get(why);
        end(cut);
        work.fail(Job.BASE.title(), error());
        Log.w(TAG, "끊긴 설치를 잇지 않음: " + cut);
        changed();
        return Job.BASE.title() + ": " + error();
    }

    /** 안 된 채로 끝낸다. 쓰던 우분투를 아직 바꾸지 않았으면 그것을 그대로 쓴다 */
    private void end(Setup s) {
        try {
            if (s.untouched()) disks.done();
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

    /** @return 시작한 일. 다른 일이 돌고 있으면 null */
    private synchronized GuestRun launch(Setup s) {
        if (active) return null;
        phone.keepAlive();
        if (!work.take(Job.BASE.title)) return null;
        active = true;
        cancelled = finishedOk = false;
        error = null;
        said(() -> Texts.get(R.string.setup_preparing), 0, 0);
        GuestRun mine = last = new GuestRun();
        changes.incrementAndGet();
        worker.execute(() -> run(s, mine));
        return mine;
    }

    private void said(Supplier<String> text, long done, long total) {
        step = text;
        this.done = done;
        this.total = total;
        changed();
    }

    private void run(Setup s, GuestRun mine) {
        boolean stopped = false;
        try {
            long need = baseFree(), free = freeBytes();
            if (free < need) throw new ShownFailure(() -> Texts.get(R.string.setup_space, (need - free + (1L << 20) - 1) >> 20));
            disks.write(s);   // 여기부터는 앱이 죽어도 이어진다. 권한을 받는 순간 안드로이드가 앱을 내릴 수도 있다
            if (grants.missing()) {
                said(() -> Texts.get(R.string.setup_granting), 0, 0);
                grants.get();
            }
            if (s.fresh() != Fresh.MISSING) {
                stopped = true;
                users(GuestUsers::stop);
                vm.powerOff();   // 켜져 있으면 켜라는 말이 아무 일도 하지 않아 새 디스크를 만들 틈이 없다
            }
            checkStop();
            vm.install(new VmInstall.Watch() {
                @Override public void said(InstallStep i) { AvfSetup.this.said(i::text, i.done(), i.all()); }

                @Override public IOException stop(InstallStep i) { return enough(s, i); }
            });
            disks.done();
            finishedOk = true;
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "우분투를 깔지 못함", e);
            error = () -> FailureText.text(e);
            Setup left = disks.setup();   // 켜는 쪽이 디스크를 만들었으면 바뀌어 있다
            if (left != null) end(left);
        }
        changes.incrementAndGet();
        if (stopped) users(GuestUsers::resume);
        if (finishedOk) users(GuestUsers::installed);
        Supplier<String> why = error;
        if (cancelled) error = null;   // 사람이 멈춘 것은 안 된 것이 아니다: 화면은 이어서 하기만 보인다
        step = () -> "";
        done = total = 0;
        active = false;
        if (error != null) work.fail(Job.BASE.title(), why.get());
        work.free();
        mine.end(why, List.of());   // 자리를 비운 뒤에: 기다리던 명령이 다음 일을 바로 할 수 있게
        changed();
    }

    private void checkStop() throws IOException {
        if (cancelled) throw new ShownFailure(() -> Texts.get(R.string.install_stopped));
    }

    /** @return 여기서 그만둘 까닭. 이어 가면 null */
    private IOException enough(Setup s, InstallStep i) {
        if (cancelled) return new ShownFailure(() -> Texts.get(R.string.install_stopped));
        // 와이파이로 시작했는데 끊겨 모바일 데이터로 바뀌었다: 사람이 허락한 적이 없다
        return i.downloads() && !s.metered() && phone.metered() ? new ShownFailure(() -> Texts.get(R.string.setup_metered)) : null;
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
        return "Ubuntu: " + state + (active ? " · " + progress() : error == null ? "" : " · " + error());
    }

    @Override public String videoDecode() { return Texts.get(R.string.setup_not_here); }
}
