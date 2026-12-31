package io.github.gjaku1031.pocketop.backup;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.AvfGuest;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmService;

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
    private final Context c;

    /**
     * 만든다.
     *
     * @param c 아무 Context
     */
    public AvfGuestBackup(Context c) { this.c = c.getApplicationContext(); }

    /** 우분투를 켜고 (켜져 있으면 바로) 그 안의 도구에 닿는다. 켜지 못했으면 처음 부를 때 까닭이 난다 */
    static HomeTool ubuntu(Consumer<String> progress) throws IOException {
        AvfGuest guest = (AvfGuest) Guest.get();   // 이 판에는 이것뿐이다 (EngineParts)
        if (!guest.available()) throw new ShownFailure(() -> Texts.get(R.string.install_need_ubuntu));
        progress.accept(Texts.get(R.string.terminal_starting));
        guest.ready();
        return new HomeTool(guest::startAsRoot, guest.script("pocketop-home"));
    }

    @Override public int format() { return Backup.VM_FORMAT; }

    @Override public void write(Backup.Writer w, long now, Backup.Progress p) throws IOException {
        if (!Guest.get().state().installed) {
            // 홈의 디스크만 남아 있으면 담을 홈이 있는데 켤 우분투가 없다: 홈 없는 백업을 됐다고 하지 않는다
            if (VmService.disks(c).home().exists()) throw new ShownFailure(() -> Texts.get(R.string.install_need_ubuntu));
            return;
        }
        HomeTool ubuntu = ubuntu(p::on);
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
        ImportResults results = new ImportResults(c);
        Work app = kept -> {
            if (plan.appFiles) Backup.moveInto(new File(stage, BackupEntries.APP_FILES), files);
            List<String> off = Backup.applyPrefs(c, same ? prefs : table.kept, same && plan.prefs != null, keepLocked);
            if (!off.isEmpty()) p.on(Texts.get(R.string.set_kept_off, String.join(", ", off)));
            Backup.deleteTree(stage);
            ImportReport report = ImportReport.of(plan, kept, table == null ? new ArrayList<>() : table.left);
            results.save(report, true);
            return report;
        };
        if (plan.guest) withHome(from, plan, p, results, app);
        else app.after(null);
        return () -> Texts.get(R.string.import_see_result);
    }

    /** 앱의 설정과 파일을 넣고 결과를 적는다 */
    private interface Work {
        /** @param kept 쓰던 홈을 둔 폴더. 두지 않았으면 null */
        ImportReport after(String kept) throws IOException;
    }

    private void withHome(Backup.Archive from, ImportPlan plan, Backup.Progress p, ImportResults results, Work app) throws IOException {
        HomeImport home = new HomeImport(ubuntu(p::on), this::freeBytes, SystemClock::elapsedRealtime, p);
        String kept = home.run(from, plan);
        ImportReport report = HomeImport.after(kept, () -> {
            results.save(ImportReport.of(plan, kept, List.of(), false), true);
            home.trim(plan);
            return app.after(kept);
        });
        home.basics(plan.basics);
        ImportResults.writeNote(report);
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
