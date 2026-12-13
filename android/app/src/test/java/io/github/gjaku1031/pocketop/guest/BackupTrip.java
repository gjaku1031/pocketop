package io.github.gjaku1031.pocketop.guest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

/** 다른 꾸러미의 시험이 쓰는 백업 왕복: 앱 파일은 진짜 파일 꼴과 암호로, 우분투는 폴더째 옮겨 (게스트 tar 가 없다) */
public final class BackupTrip {
    private static final String PASSWORD = "testpass123";
    private final byte[] file;
    /** null 이면 우분투가 들지 않은 백업 */
    private final Path ubuntu;

    private BackupTrip(byte[] file, Path ubuntu) { this.file = file; this.ubuntu = ubuntu; }

    /** filesDir 을 백업한다. 우분투가 있으면 keep 에 떠 둔다 */
    public static BackupTrip export(File files, Path keep) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(out, PASSWORD.toCharArray(), t -> { }, BackupWriterTest.JVM);
        Backup.addAppFiles(w, files);
        w.close();
        Path now = files.toPath().resolve(BackupEntries.GUEST_DIR);
        if (!Files.isDirectory(now)) return new BackupTrip(out.toByteArray(), null);
        copy(now, keep);
        return new BackupTrip(out.toByteArray(), keep);
    }

    /** {@link Backup#restore} 의 차례로 바꾼다. 우분투가 들었으면 {@link #finish} 나 {@link #reopen} 을 불러야 끝난다 */
    public void swap(File files) throws IOException {
        File stage = new File(files, ImportSwap.STAGE);
        Trees.removeTree(stage);
        Files.createDirectories(stage.toPath());
        try (InputStream in = new GZIPInputStream(BackupCipher.decrypt(new ByteArrayInputStream(file), PASSWORD.toCharArray()))) {
            Backup.unpack(in, stage, null, t -> { });
        }
        if (ubuntu == null) { ImportSwap.extensionsOnly(files, stage); return; }
        copy(ubuntu, stage.toPath().resolve(BackupEntries.GUEST_DIR));
        ImportSwap.swap(files, stage, root -> { });
    }

    public static void finish(File files) throws IOException { ImportSwap.commit(files); reopen(files); }

    /** 앱이 다시 떴다 (GuestInstall.recoverInterruptedImport) */
    public static void reopen(File files) throws IOException {
        ImportSwap.undo(files);
        for (File f : ImportSwap.sweep(files)) Trees.removeTree(f);
    }

    private static void copy(Path from, Path to) throws IOException {
        java.util.List<Path> all;
        try (java.util.stream.Stream<Path> s = Files.walk(from)) { all = s.toList(); }
        for (Path p : all) {
            Path t = to.resolve(from.relativize(p).toString());
            if (Files.isDirectory(p)) Files.createDirectories(t); else Files.copy(p, t);
        }
    }
}
