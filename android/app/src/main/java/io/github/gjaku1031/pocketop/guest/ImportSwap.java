package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.extension.PhoneRecords;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 가져오기의 우분투 바꿔치기 (#103). 예전 우분투는 {@link #OLD} 에 두었다가 설정까지 다 넣은 뒤({@link #commit})에만 버린다.
 * 그 전에 실패하거나 앱이 죽으면 {@link #undo} 가 예전 것을 제자리로 돌린다: 바꾸는 중이라는 표시({@link #MARK})를 먼저 남긴다.
 * 확장의 장부({@link PhoneRecords})도 우분투와 한 벌이라 같이 바꾸고 같이 돌린다 (#35): 따로 놀면 우분투에 없는 확장을 깔린 것으로 안다.
 * 이름 바꾸기는 같은 폴더 안이라 바로 끝난다. 수 GB 를 지우는 일은 이름을 바꿔 치워 두고 따로 한다 ({@link #sweep}).
 */
final class ImportSwap {
    static final String OLD = "linuxfs.old", OLD_EXTENSIONS = PhoneRecords.DIR + ".old", MARK = "linuxfs.import-swap", STAGE = "import", TRASH = "linuxfs.trash-";
    private static final String HAD = "had", NONE = "none";

    private ImportSwap() { }

    /** 그 rootfs 의 프로그램을 끝낸다. 끝나지 않는 것이 있으면 던진다 */
    interface Stop { void guest(File root) throws IOException; }

    /** stage 의 우분투를 제자리에 넣는다. 게스트 프로그램이 다 끝나지 않았으면 아무것도 바꾸지 않는다. 뒤에 {@link #commit} 이나 {@link #undo} 를 부른다 */
    static void swap(File files, File stage, Stop stop) throws IOException {
        undo(files);
        File now = new File(files, BackupEntries.GUEST_DIR), in = new File(stage, BackupEntries.GUEST_DIR), old = new File(files, OLD);
        Trees.removeTree(old);
        boolean had = exists(now);
        if (had) stop.guest(now);
        File phone = new File(files, PhoneRecords.DIR), phoneIn = stagedExtensions(stage), phoneOld = new File(files, OLD_EXTENSIONS);
        Trees.removeTree(phoneOld);
        Files.createDirectories(phone.toPath());   // 없던 장부도 치울 것이 있어야 한다: undo 는 치워 둔 것이 있는지로 바꿨는지를 안다
        PhoneRecords.markRestored(phoneIn);
        Files.write(mark(files), (had ? HAD : NONE).getBytes(StandardCharsets.US_ASCII));
        if (had && !now.renameTo(old)) { undo(files); throw new ShownFailure(Texts.get(R.string.backup_no_move_ubuntu)); }
        if (!in.renameTo(now)) { undo(files); throw new ShownFailure(Texts.get(R.string.backup_no_swap_ubuntu)); }
        if (!phone.renameTo(phoneOld) || !phoneIn.renameTo(phone)) { undo(files); throw new ShownFailure(Texts.get(R.string.backup_no_move_file, PhoneRecords.DIR)); }
    }

    /**
     * 우분투가 들지 않은 백업의 확장 장부. 지금 우분투가 있으면 장부는 그것의 것이므로 백업의 것을 버리고,
     * 없으면 통째로 바꾼다: 우분투를 깔고 나면 그 장부대로 다시 깔지 묻는다.
     */
    static void extensionsOnly(File files, File stage) throws IOException {
        File in = stagedExtensions(stage), phone = new File(files, PhoneRecords.DIR);
        if (!in.isDirectory()) return;
        if (exists(new File(files, BackupEntries.GUEST_DIR))) { Trees.removeTree(in); return; }
        if (exists(phone) && !phone.renameTo(trash(files, PhoneRecords.DIR)) || !in.renameTo(phone))
            throw new ShownFailure(Texts.get(R.string.backup_no_move_file, PhoneRecords.DIR));
    }

    private static File stagedExtensions(File stage) { return new File(stage, BackupEntries.APP_FILES + PhoneRecords.DIR); }

    /** 가져오기가 끝까지 됐다. 남은 {@link #OLD} 는 버릴 것이다 */
    static void commit(File files) throws IOException { Files.deleteIfExists(mark(files)); }

    /**
     * 끝나지 않은 바꿔치기를 전으로 돌린다. 여러 번 불러도 된다.
     * @return 우분투가 바뀌었으면 true
     */
    static boolean undo(File files) throws IOException {
        File now = new File(files, BackupEntries.GUEST_DIR), old = new File(files, OLD);
        boolean marked = Files.isRegularFile(mark(files));
        // 표시가 없는데 우분투도 없고 예전 것만 있다: 표시를 남기지 않던 판에서 끊겼다
        if (!marked) return !exists(now) && exists(old) && restore(old, now);
        boolean had = !NONE.equals(new String(Files.readAllBytes(mark(files)), StandardCharsets.US_ASCII));
        boolean replaced = exists(now) && (had ? exists(old) : true);
        if (replaced) {
            if (!now.renameTo(trash(files, "failed"))) throw new IOException("가져오던 우분투를 치우지 못함");
        }
        boolean back = exists(old) && !exists(now) && restore(old, now);
        File phone = new File(files, PhoneRecords.DIR), phoneOld = new File(files, OLD_EXTENSIONS);
        if (exists(phoneOld)) {
            if (exists(phone) && !phone.renameTo(trash(files, PhoneRecords.DIR)) || !phoneOld.renameTo(phone)) throw new IOException("예전 확장 장부를 되돌리지 못함");
        }
        commit(files);
        return replaced || back;
    }

    private static boolean restore(File old, File now) throws IOException {
        if (!old.renameTo(now)) throw new IOException("예전 우분투를 되돌리지 못함 (files/" + OLD + " 에 남아 있음)");
        return true;
    }

    /**
     * 끊긴 가져오기가 남긴 것(수 GB)을 버릴 이름으로 바꾼다. 새 가져오기가 쓰는 이름과 겹치지 않아 지우는 동안 시작해도 된다.
     * {@link #undo} 뒤에 부른다.
     * @return 지울 것들 ({@link Trees#removeTree})
     */
    static List<File> sweep(File files) {
        List<File> out = new ArrayList<>();
        String[] before = files.list((d, n) -> n.startsWith(TRASH));   // 앱의 폴더 바로 아래라 이름은 모두 우리 것이다
        if (before != null) for (String n : before) out.add(new File(files, n));
        for (String n : new String[]{OLD, OLD_EXTENSIONS, STAGE}) {
            File f = new File(files, n), to = trash(files, n);
            if (exists(f) && f.renameTo(to)) out.add(to);
        }
        return out;
    }

    private static File trash(File files, String what) { return new File(files, TRASH + what + "-" + Long.toHexString(System.nanoTime())); }
    private static java.nio.file.Path mark(File files) { return new File(files, MARK).toPath(); }
    private static boolean exists(File f) { return Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS); }
}
