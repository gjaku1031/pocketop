package io.github.gjaku1031.pocketop.report;

import static java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE;
import static java.nio.file.attribute.PosixFilePermission.GROUP_READ;
import static java.nio.file.attribute.PosixFilePermission.OWNER_READ;
import static java.nio.file.attribute.PosixFilePermission.OWNER_WRITE;

import android.content.Context;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 진단 도구가 읽는 로그를 adb 셸이 읽을 수 있는 자리에 복사한다 ({@code pocketop "debug files"}). 밖에 내는 release 종류에서는 run-as 가 안 된다.
 * 자리는 앱 전용 바깥 저장소({@code Android/data/<패키지>/files/debug})다: adb 셸은 읽고, 안드로이드 11 부터 다른 앱은 읽지 못한다.
 * 앱의 파일은 주인만 읽는 600 이고 Files.copy 는 그 권한째 옮긴다. 안드로이드 17 은 그대로 지켜 셸도 막힌다: 복사본은 640 으로 둔다.
 * 그 자리의 그룹(ext_data_rw)에 셸이 들어 있고, 그 밖(다른 앱)에는 열지 않는다.
 * 정해 둔 로그만 옮긴다. 키·설정·백업·우분투 파일은 옮기지 않는다. 개발자 옵션을 끄면 지운다.
 */
public final class DebugFiles {
    private static final String TAG = "Pocketop";   // 폰 화면(PocketopActivity)과 같은 태그

    /** {files 아래의 폴더, 이름의 끝}. tools/dev/adb-env.sh 의 도구들이 읽는 것과 같다 */
    private static final String[][] LOGS = {{"gui", ".log"}, {"", "guest-install.log"}, {"moonlight", "frames.csv"}, {"moonlight/log", ".log"}, {"moonlight/log/bad", ".csv"}};

    private DebugFiles() { }

    private static File dir(Context c) {
        File out = c.getExternalFilesDir(null);
        return out == null ? null : new File(out, "debug");
    }

    /**
     * 앱 폴더의 로그를 바깥 저장소의 debug 폴더로 옮겨 셸({@code adb pull})이 읽게 한다 (디버그 인텐트). 앞의 복사본은 지운다.
     *
     * @param c 아무 Context
     * @return 답 한 줄 (옮긴 수, 또는 실패 까닭)
     */
    @NotShown("디버그 인텐트의 답")
    public static String copy(Context c) {
        File to = dir(c);
        if (to == null) return "실패: 바깥 저장소가 없음";
        try {
            clear(to);
            return "복사함 " + copy(c.getFilesDir(), to) + "개";
        } catch (IOException e) {
            android.util.Log.w(TAG, "로그를 복사하지 못함", e);
            clear(c);
            return "실패: 복사하지 못함 (까닭은 로그에)";
        }
    }

    /**
     * 돌려주는 값: 옮긴 파일 수. 셸이 읽지 못할 것이 하나라도 있으면 던진다
     *
     * @param from 앱의 files 폴더
     * @param to   바깥 저장소의 debug 폴더
     * @return 옮긴 파일 수
     * @throws IOException 복사하지 못했거나 복사본을 셸이 읽지 못한다
     */
    public static int copy(File from, File to) throws IOException {
        int n = 0;
        for (String[] l : LOGS) {
            File[] found = new File(from, l[0]).listFiles((d, name) -> name.endsWith(l[1]));
            if (found == null) continue;
            for (File f : found) {
                // 앱 폴더에는 같은 uid 의 게스트가 쓸 수 있다: 다른 파일을 가리키는 링크는 따라가지 않는다
                if (!Files.isRegularFile(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
                File out = new File(new File(to, l[0]), f.getName());
                Files.createDirectories(out.getParentFile().toPath());
                Files.copy(f.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
                letGroupRead(out.toPath(), to.toPath());
                n++;
            }
        }
        return n;
    }

    private static void letGroupRead(Path file, Path root) throws IOException {
        // 옛 안드로이드는 이 자리의 권한을 스스로 정하고 바꾸기를 안 받을 수 있다: 이미 읽히면 두고, 바꾼 뒤에는 정말 바뀌었는지 본다
        if (!groupCan(file, GROUP_READ)) Files.setPosixFilePermissions(file, Set.of(OWNER_READ, OWNER_WRITE, GROUP_READ));
        if (!groupCan(file, GROUP_READ)) throw new IOException("복사본을 셸이 읽지 못함: " + file);
        // 폴더는 보기만 한다: 앱이 폴더의 권한을 바꾸면 setgid 가 풀려 안의 파일이 셸의 그룹을 잃는다
        for (Path d = file.getParent(); d.startsWith(root); d = d.getParent())
            if (!groupCan(d, GROUP_READ) || !groupCan(d, GROUP_EXECUTE)) throw new IOException("복사한 폴더를 셸이 열지 못함: " + d);
    }

    private static boolean groupCan(Path p, PosixFilePermission what) throws IOException { return Files.getPosixFilePermissions(p).contains(what); }

    /**
     * 바깥 저장소의 debug 폴더를 지운다 (로그가 오래 남지 않게). 지우지 못하면 로그에 남기고 넘어간다.
     *
     * @param c 아무 Context
     */
    public static void clear(Context c) {
        File d = dir(c);
        try {
            if (d != null) clear(d);
        } catch (IOException e) {
            android.util.Log.w(TAG, "복사해 둔 로그를 지우지 못함", e);
        }
    }

    private static void clear(File dir) throws IOException {
        if (!dir.isDirectory()) return;
        List<Path> all = new ArrayList<>();
        try (java.util.stream.Stream<Path> s = Files.walk(dir.toPath())) { s.forEach(all::add); }
        for (int i = all.size() - 1; i >= 0; i--) Files.delete(all.get(i));
    }
}
