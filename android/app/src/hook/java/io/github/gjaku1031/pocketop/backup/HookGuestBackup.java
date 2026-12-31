package io.github.gjaku1031.pocketop.backup;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.GuestFiles;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.GuestNotes;
import io.github.gjaku1031.pocketop.guest.GuestSize;
import io.github.gjaku1031.pocketop.guest.ImportSwap;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.guest.Trees;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** 지금 판의 {@link GuestBackup}: 앱 폴더 안의 rootfs 를 게스트 tar 로 담고 ({@link GuestTar}), 폴더째 바꾼다 ({@link ImportSwap}) */
public final class HookGuestBackup implements GuestBackup {
    private static final String TAG = Backup.TAG;
    /** 우분투 안에서 본 알림 파일 (옮기지 못한 설정과, 이전 앱의 경로가 든 파일) */
    private static final String REPORT = "/var/lib/pocketop/import-report.txt";

    private final Context c;
    private final File files;
    private final GuestInstall install;

    /**
     * 만든다. 앞 가져오기가 끊긴 것이 있으면 여기서 정리된다 ({@link GuestInstall#get}).
     *
     * @param c 아무 Context
     */
    public HookGuestBackup(Context c) {
        this.c = c;
        files = c.getFilesDir();
        install = GuestInstall.get(c);
    }

    /** 우분투는 게스트 tar 로 (이름을 바이트 그대로, {@link GuestTar}). 쪽지는 그보다 먼저: 게스트 tar 가 tar 끝 표시까지 쓴다 */
    @Override public void write(Backup.Writer w, long now, Backup.Progress p) throws IOException {
        File f = new File(files, BackupEntries.GUEST_DIR);
        if (!f.exists()) return;
        p.on(Texts.get(R.string.backup_adding_ubuntu));
        addNotes(w, f, now);
        GuestTar.create(w, files, GuestTar.GUEST, new File(c.getCacheDir(), "backup-tar-c.log"));
    }

    /** 우분투의 쪽지 둘 ({@link GuestNotes}) */
    static void addNotes(Backup.Writer w, File root, long now) throws IOException {
        Backup.note(w, BackupEntries.GUEST_ABOUT, now, () -> GuestNotes.about(root, GuestSize.measure(root, 0)));
        Backup.note(w, BackupEntries.GUEST_PACKAGES, now, () -> GuestNotes.packages(root));
    }

    @Override public long freeBytes() { return install.freeBytes(); }
    @Override public boolean leftovers() { return ImportSwap.leftovers(files); }

    @Override public Backup.GuestSink sink(File stage) {
        return GuestTar.extractor(stage, new File(c.getCacheDir(), "backup-tar-x.log"), install::freeBytes);
    }

    @Override public void check(File stage) throws IOException {
        if (!new File(stage, BackupEntries.GUEST_DIR + "/usr/bin/bash").isFile()) throw new ShownFailure(() -> Texts.get(R.string.backup_ubuntu_incomplete));
        lockDir(new File(stage, BackupEntries.GUEST_DIR));
    }

    /** /var/lock 이 가리키는 폴더. /run 안은 백업에 담지 않고, 부팅이 없는 우분투라 만들어 주는 것도 없다 */
    static void lockDir(File root) throws IOException {
        File lock = new File(root, "run/lock");
        if (new Backup.SafeDirs(root).safe(lock)) Files.createDirectories(lock.toPath());
    }

    /**
     * {@inheritDoc}
     * 우리 게스트 파일을 이 앱의 것으로 맞추고(위젯 이름이 바뀌므로 데스크탑이 뜨기 전에 새 위젯이 있어야 한다), 배치 파일의 위젯 이름을 바꾼다
     */
    @Override public String adopt(File stage, Relocation move, List<String> left) throws IOException {
        File root = new File(stage, BackupEntries.GUEST_DIR);
        try {
            GuestFiles.Source apk = path -> c.getAssets().open(path);
            Backup.SafeDirs dirs = new Backup.SafeDirs(root);
            // 백업의 폴더가 링크면 지금 쓰는 우분투에 쓰게 된다: 그때는 바꿔 넣은 뒤의 맞추기(LinuxRuntime)에 맡긴다
            boolean plain = true;
            for (GuestFiles.Entry e : GuestFiles.index(apk)) plain &= dirs.safe(new File(root, e.path).getParentFile());
            if (plain) GuestFiles.sync(apk, root, null);
            else Log.w(TAG, "게스트 파일 자리가 링크라 지금 맞추지 않음");
        } catch (FileNotFoundException e) {
            Log.w(TAG, "게스트 파일이 안 든 APK (로컬 빌드): 백업의 것을 쓴다", e);
        }
        if (move.renameWidget(root)) Log.i(TAG, "상단바 위젯 이름을 이 앱의 것으로 바꿈");
        StringBuilder head = new StringBuilder(Texts.get(R.string.import_report_again)).append('\n');
        if (!left.isEmpty()) head.append('\n').append(Texts.get(R.string.import_report_settings)).append('\n').append(String.join("\n", left)).append('\n');
        File f = new File(root, REPORT.substring(1));
        if (!new Backup.SafeDirs(root).safe(f.getParentFile())) throw new ShownFailure(() -> Texts.get(R.string.backup_ubuntu_incomplete));
        Files.createDirectories(f.getParentFile().toPath());
        Files.deleteIfExists(f.toPath());
        Files.write(f.toPath(), move.report(head.toString(), Texts.get(R.string.import_report_files)));
        return REPORT;
    }

    @Override public void swap(File stage) throws IOException { ImportSwap.swap(files, stage, install::stopGuest); }

    @Override public void commit() throws IOException {
        Trees.flush();   // 표시를 지우면 예전 우분투를 버린다: 새것이 먼저 디스크에 닿아야 한다
        ImportSwap.commit(files);
        LinuxRuntime.rootReplaced();
    }

    @Override public void back() throws IOException {
        try {
            if (ImportSwap.undo(files)) LinuxRuntime.rootReplaced();
        } finally {
            install.resumeGuest();
        }
    }

    @Override public void clear() { Backup.deleteTree(new File(files, ImportSwap.OLD)); }
    @Override public List<File> trash() { return ImportSwap.trash(files); }
}
