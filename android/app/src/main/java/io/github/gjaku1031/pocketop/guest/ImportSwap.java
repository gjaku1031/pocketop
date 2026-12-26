package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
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
 * 가져오기의 우분투 바꿔치기. 예전 우분투는 {@link #OLD} 에 두었다가 설정까지 다 넣은 뒤({@link #commit})에만 버린다.
 * 그 전에 실패하거나 앱이 죽으면 {@link #undo} 가 예전 것을 제자리로 돌린다: 바꾸는 중이라는 표시({@link #MARK})를 먼저 남긴다.
 * 이름 바꾸기는 같은 폴더 안이라 바로 끝난다. 수 GB 를 지우는 일은 이름을 바꿔 치워 두고 따로 한다 ({@link #sweep}).
 */
public final class ImportSwap {
    public static final String OLD = "linuxfs.old", MARK = "linuxfs.import-swap", STAGE = "import", TRASH = "linuxfs.trash-";
    private static final String HAD = "had", NONE = "none";
    /** 확장을 없애기 전 판이 우분투와 함께 바꾸던 확장의 장부를 치워 둔 자리 (ADR-0069). 남아 있으면 {@link #sweep} 이 버린다 */
    private static final String OLD_EXTENSIONS = "extensions.old";

    private ImportSwap() { }

    /** 갈아 끼우기 전에 지금 우분투의 프로그램을 끝내는 길 (앱에서는 {@code GuestInstall.stopGuest}) */
    public interface Stop {
        /**
         * 그 rootfs 안의 게스트 프로그램을 끝낸다.
         *
         * @param root 갈아 끼울 rootfs
         * @throws IOException 끝나지 않은 것이 있다
         */
        void guest(File root) throws IOException;
    }

    /**
     * stage 의 우분투를 제자리에 넣는다. 게스트 프로그램이 다 끝나지 않았으면 아무것도 바꾸지 않는다. 뒤에 {@link #commit} 이나 {@link #undo} 를 부른다.
     *
     * @param files 앱의 files 폴더
     * @param stage 가져온 우분투를 풀어 둔 폴더 (그 안의 {@code LinuxRuntime.DIR})
     * @param stop  지금 우분투의 프로그램을 끝낼 길
     * @throws IOException 프로그램이 끝나지 않았거나 이름을 바꾸지 못했다 (바꾸지 못했으면 되돌려 둔다)
     */
    public static void swap(File files, File stage, Stop stop) throws IOException {
        undo(files);
        File now = new File(files, LinuxRuntime.DIR), in = new File(stage, LinuxRuntime.DIR), old = new File(files, OLD);
        Trees.removeTree(old);
        boolean had = exists(now);
        if (had) stop.guest(now);
        Files.write(mark(files), (had ? HAD : NONE).getBytes(StandardCharsets.US_ASCII));
        if (had && !now.renameTo(old)) { undo(files); throw new ShownFailure(() -> Texts.get(R.string.backup_no_move_ubuntu)); }
        if (!in.renameTo(now)) { undo(files); throw new ShownFailure(() -> Texts.get(R.string.backup_no_swap_ubuntu)); }
    }

    /**
     * 가져오기가 끝까지 됐다: 표시를 지운다. 남은 {@link #OLD} 는 버릴 것이다.
     *
     * @param files 앱의 files 폴더
     * @throws IOException 표시를 지우지 못했다
     */
    public static void commit(File files) throws IOException { Files.deleteIfExists(mark(files)); }

    /**
     * 끝나지 않은 바꿔치기를 전으로 돌린다. 여러 번 불러도 된다.
     * @param files 앱의 files 폴더
     * @return 우분투가 바뀌었으면 true
     * @throws IOException 이름을 되돌리지 못했다
     */
    public static boolean undo(File files) throws IOException {
        File now = new File(files, LinuxRuntime.DIR), old = new File(files, OLD);
        boolean marked = Files.isRegularFile(mark(files));
        // 표시가 없는데 우분투도 없고 예전 것만 있다: 표시를 남기지 않던 판에서 끊겼다
        if (!marked) return !exists(now) && exists(old) && restore(old, now);
        boolean had = !NONE.equals(new String(Files.readAllBytes(mark(files)), StandardCharsets.US_ASCII));
        boolean replaced = exists(now) && (had ? exists(old) : true);
        if (replaced) {
            if (!now.renameTo(trash(files, "failed"))) throw new IOException("가져오던 우분투를 치우지 못함");
        }
        boolean back = exists(old) && !exists(now) && restore(old, now);
        commit(files);
        return replaced || back;
    }

    private static boolean restore(File old, File now) throws IOException {
        if (!old.renameTo(now)) throw new IOException("예전 우분투를 되돌리지 못함 (files/" + OLD + " 에 남아 있음)");
        return true;
    }

    /**
     * 바꿔치기가 끝나지 않은 채 남아 있는지.
     *
     * @param files 앱의 files 폴더
     * @return {@link #undo} 가 되돌릴 것이 있으면 true
     */
    static boolean pending(File files) { return exists(mark(files).toFile()) || exists(new File(files, OLD)); }

    /**
     * 끊긴 가져오기가 남긴 것(수 GB)을 버릴 이름으로 바꾼다. 새 가져오기가 쓰는 이름과 겹치지 않아 지우는 동안 시작해도 된다.
     * {@link #undo} 뒤에 부른다.
     * @param files 앱의 files 폴더
     * @return 지울 것들 ({@link Trees#removeTree})
     */
    public static List<File> sweep(File files) {
        List<File> out = trash(files);
        for (String n : new String[]{OLD, OLD_EXTENSIONS, STAGE}) {
            File f = new File(files, n), to = trash(files, n);
            if (exists(f) && f.renameTo(to)) out.add(to);
        }
        return out;
    }

    /**
     * 버릴 이름으로 이미 바꿔 둔 것들. {@link #sweep} 과 달리 다른 것의 이름은 바꾸지 않는다.
     *
     * @param files 앱의 files 폴더
     * @return 지울 것들. 없으면 빈 목록
     */
    public static List<File> trash(File files) {
        List<File> out = new ArrayList<>();
        String[] before = files.list((d, n) -> n.startsWith(TRASH));   // 앱의 폴더 바로 아래라 이름은 모두 우리 것이다
        if (before != null) for (String n : before) out.add(new File(files, n));
        return out;
    }

    /**
     * 앞 가져오기가 남긴 것(수 GB)이 아직 있는지: 있으면 지금 빈자리는 곧 늘어날 값이다.
     *
     * @param files 앱의 files 폴더
     * @return 풀던 것, 예전 우분투, 버릴 것 가운데 하나라도 있으면 true
     */
    public static boolean leftovers(File files) {
        return exists(new File(files, STAGE)) || exists(new File(files, OLD)) || !trash(files).isEmpty();
    }

    private static File trash(File files, String what) { return new File(files, TRASH + what + "-" + Long.toHexString(System.nanoTime())); }
    private static java.nio.file.Path mark(File files) { return new File(files, MARK).toPath(); }
    private static boolean exists(File f) { return Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS); }
}
