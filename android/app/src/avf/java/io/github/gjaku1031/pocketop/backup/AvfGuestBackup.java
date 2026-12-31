package io.github.gjaku1031.pocketop.backup;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;
import io.github.gjaku1031.pocketop.vm.VmPort;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * avf 판의 {@link GuestBackup}: 가상 머신의 우분투. 디스크를 통째로 담거나 바꾸지 않고 홈과 목록만 옮긴다 ({@link HomeExport}, {@link HomeImport}).
 * 지금 판의 백업도 같은 길로 가져온다.
 */
public final class AvfGuestBackup implements GuestBackup {
    private static VmClient machine;

    private final Context c;

    /**
     * 만든다.
     *
     * @param c 아무 Context
     */
    public AvfGuestBackup(Context c) { this.c = c.getApplicationContext(); }

    /** 우분투를 켜고 (켜져 있으면 바로) 그 안의 도구에 닿는다 */
    static HomeTool ubuntu(Context c, Consumer<String> progress) throws IOException {
        if (!GuestState.read().stage1Done()) throw new ShownFailure(() -> Texts.get(R.string.install_need_ubuntu));
        VmPort.of(c).start(0, progress);
        Relay relay = new Relay(machine(c));
        return new HomeTool((user, argv) -> relay.start(new RelayCommand(argv).user(user)));
    }

    private static synchronized VmClient machine(Context c) {
        if (machine == null) machine = new VmClient(c.getApplicationContext());
        return machine;
    }

    @Override public int format() { return Backup.VM_FORMAT; }

    @Override public void write(Backup.Writer w, long now, Backup.Progress p) throws IOException {
        if (!GuestState.read().installed) return;
        HomeTool ubuntu = ubuntu(c, p::on);
        p.on(Texts.get(R.string.export_adding_home));
        new HomeExport(ubuntu).write(w, now);
    }

    @Override public long freeBytes() { return UbuntuSetup.get(c).freeBytes(); }
    @Override public boolean leftovers() { return false; }

    @Override public Importer importer() { return this::bringIn; }

    private Supplier<String> bringIn(Backup.Archive from, Backup.Progress p, boolean swap, boolean keepLocked) throws IOException {
        File files = c.getFilesDir(), stage = new File(files, Backup.STAGE);
        if (!stage.mkdirs()) throw new ShownFailure(() -> Texts.get(R.string.backup_no_stage));
        ImportPlan plan = HomeImport.look(from, stage, SystemClock::elapsedRealtime, p);
        if (!plan.guest && !plan.appFiles && plan.prefs == null) throw new ShownFailure(() -> Texts.get(R.string.backup_not_backup));
        Map<String, Map<String, Object>> prefs = plan.prefs == null ? Map.of() : BackupPrefs.fromJson(plan.prefs);
        boolean same = c.getPackageName().equals(plan.pkg);
        ImportPrefs table = same ? null : new ImportPrefs(prefs);
        if (!swap) {
            Log.i(Backup.TAG, "끝: 읽어 봄, 옮길 항목 " + plan.items + "개, " + Backup.mb(plan.bytes));
            Backup.deleteTree(stage);
            return null;
        }
        String kept = null;
        HomeTool ubuntu = plan.guest ? ubuntu(c, p::on) : null;
        if (ubuntu != null) kept = new HomeImport(ubuntu, this::freeBytes, SystemClock::elapsedRealtime, p).run(from, plan);
        if (plan.appFiles) Backup.moveInto(new File(stage, BackupEntries.APP_FILES), files);
        List<String> off = Backup.applyPrefs(c, same ? prefs : table.kept, same && plan.prefs != null, keepLocked);
        if (!off.isEmpty()) p.on(Texts.get(R.string.set_kept_off, String.join(", ", off)));
        Backup.deleteTree(stage);
        ImportReport report = ImportReport.of(plan, kept, table == null ? new ArrayList<>() : table.left);
        ImportResults results = new ImportResults(c);
        results.save(report, true);
        if (ubuntu != null) {
            new HomeImport(ubuntu, this::freeBytes, SystemClock::elapsedRealtime, p).basics(plan.basics);
            ImportResults.writeNote(ubuntu, report);
        }
        return () -> Texts.get(R.string.import_see_result);
    }

    // 통째로 바꾸는 판의 차례. importer 가 있어 불리지 않는다
    @Override public Backup.GuestSink sink(File stage) { throw new IllegalStateException(); }
    @Override public void check(File stage) { throw new IllegalStateException(); }
    @Override public String adopt(File stage, Relocation move, List<String> left) { throw new IllegalStateException(); }
    @Override public void swap(File stage) { throw new IllegalStateException(); }
    @Override public void commit() { throw new IllegalStateException(); }
    @Override public void back() { throw new IllegalStateException(); }
    @Override public void clear() { throw new IllegalStateException(); }
    @Override public List<File> trash() { return List.of(); }
}
