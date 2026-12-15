package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pocketop 백업의 우분투 칸(linuxfs/…)을 tar 로 묶고 푼다 (#231).
 * Java 로 돌면 안 되는 까닭: 우분투 안에는 이름이 UTF-8 이 아닌 파일이 있고, File.list() 가 그 이름을 String 으로 만들다
 * debuggable 빌드의 CheckJNI 에서 프로세스째 abort 했다 (실기 11-30, "input is not valid Modified UTF-8"). release 빌드여도 이름이 깨진다.
 * tar 는 이름을 바이트 그대로 다룬다.
 * <ul>
 * <li>묶기: 게스트의 GNU tar (`/usr/bin/tar`, 게스트 안에서 filesDir 는 같은 경로로 보인다). 표준 출력을 백업 스트림에 그대로 잇는다.</li>
 * <li>풀기: 시스템 tar (`/system/bin/tar`, toybox). 패키지 이름을 바꾼 새 앱(#232)엔 아직 게스트가 없어서.</li>
 * </ul>
 */
public final class GuestTar {
    private static final String TAG = Backup.TAG;

    /** tar 인자 → 띄울 프로세스 */
    interface Command { ProcessBuilder build(List<String> args); }

    /** 게스트 GNU tar */
    static final Command GUEST = args -> LinuxRuntime.process("/usr/bin/tar", args.toArray(new String[0]));
    /** 안드로이드 시스템 tar (toybox) */
    static final Command SYSTEM = args -> {
        List<String> a = new ArrayList<>();
        a.add("/system/bin/tar");
        a.addAll(args);
        return new ProcessBuilder(a);
    };

    private GuestTar() { }

    /** 우분투 안에서 담지 않는 것 (filesDir 기준, 이 경로 "안"의 내용. 폴더 자체는 담는다) */
    static final String[] SKIP_INSIDE = {
            "linuxfs/tmp", "linuxfs/var/tmp", "linuxfs/var/cache/apt/archives", "linuxfs/var/cache/pocketop",
            "linuxfs/proc", "linuxfs/sys", "linuxfs/dev", "linuxfs/run",
    };
    static final String[] SKIP_NAMES = {".cache"};   // 홈 아래 캐시 (브라우저 캐시 등, 통째로)

    /**
     * filesDir 아래 linuxfs 를 묶는 GNU tar 인자. 이름은 "linuxfs/…" (백업 안 이름 규칙 그대로).
     * 캐시·임시·가상 파일시스템 자리는 안을 빼고 폴더만 (SKIP_INSIDE), 홈의 캐시(SKIP_NAMES)는 통째로 뺀다.
     * 소켓은 GNU tar 가 알아서 건너뛰고, 묶는 사이 바뀐 파일은 경고만 (종료 1). 하드 링크는 파일 그대로 (--hard-dereference).
     */
    static List<String> createArgs(String filesDir) {
        List<String> a = new ArrayList<>(Arrays.asList(
                "--create", "--file=-", "--format=gnu", "--numeric-owner", "--one-file-system", "--ignore-failed-read",
                // 하드 링크는 보통 파일로: 앱 데이터 폴더에는 하드 링크를 만들 수 없다 (SELinux, 실기 11-30 perl5.40.1 → perl)
                "--hard-dereference",
                "--warning=no-file-changed", "--warning=no-file-removed", "--warning=no-file-ignored", "--anchored"));
        for (String s : SKIP_INSIDE) a.add("--exclude=" + s + "/*");
        for (String n : SKIP_NAMES) {
            a.add("--exclude=" + BackupEntries.GUEST_DIR + "/home/*/" + n);
            a.add("--exclude=" + BackupEntries.GUEST_DIR + "/root/" + n);
        }
        a.add("--directory=" + filesDir);
        a.add(BackupEntries.GUEST_DIR);
        return a;
    }

    /** 우분투를 tar 로 묶어 w 에 잇는다. tar 끝 표시도 tar 가 쓴다. 오류 글은 log 에 */
    static void create(Backup.Writer w, File filesDir, Command cmd, File log) throws IOException {
        ProcessBuilder pb = cmd.build(createArgs(filesDir.getPath()));
        pb.redirectError(log);
        Process pr = pb.start();
        pr.getOutputStream().close();
        try (InputStream in = pr.getInputStream()) {
            w.raw("linuxfs (tar)", in);
        }
        int code = waitFor(pr);
        Log.i(TAG, "우분투 tar 끝: 종료 " + code + " · " + w.bytes + "B");
        // GNU tar: 1 = 묶는 사이 바뀐 파일이 있음 (경고), 2 = 실패
        if (code > 1) throw failed(Texts.get(R.string.backup_tar_pack_failed), code, log);
    }

    /** stage 에 푸는 tar 를 받는 쪽 (시스템 tar) */
    static Backup.GuestSink extractor(File stage, File log) { return extractor(stage, log, SYSTEM); }

    static Backup.GuestSink extractor(File stage, File log, Command cmd) {
        return new Backup.GuestSink() {
            Process pr;

            @Override public OutputStream begin() throws IOException {
                // -p: 모드 그대로 (umask 를 적용하지 않음). 소유자는 앱 사용자라 바꾸지 않는다
                ProcessBuilder pb = cmd.build(Arrays.asList("-x", "-p", "-f", "-", "-C", stage.getPath()));
                pb.redirectErrorStream(true);
                pb.redirectOutput(log);
                pr = pb.start();
                return pr.getOutputStream();
            }

            @Override public void end() throws IOException {
                pr.getOutputStream().close();
                int code = waitFor(pr);
                Log.i(TAG, "우분투 tar 풀기 끝: 종료 " + code);
                if (code != 0) throw failed(Texts.get(R.string.backup_tar_unpack_failed), code, log);
            }
        };
    }

    /**
     * 게스트의 폴더 하나를 묶은 tar (압축하지 않는다). 끝까지 읽은 때, 폴더가 없거나 묶는 사이에 바뀌었으면 던진다. 닫으면 묶던 것을 멈춘다.
     * 게스트의 tar 로 읽는 까닭: Java 로 훑으면 이름 하나에 앱이 죽을 수 있고 (F-30), 경로 안의 절대 링크는 게스트에서만 맞다 (F-56)
     *
     * @param path 게스트의 절대 경로
     */
    public static InputStream folder(String path) throws IOException { return folder(path, GUEST); }

    static InputStream folder(String path, Command cmd) throws IOException {
        // 폴더 안의 링크는 링크로 담긴다: 풀어 보는 쪽이 거절한다
        Process p = cmd.build(List.of("--create", "--file=-", "--format=gnu", "--numeric-owner", "--hard-dereference", "--directory=" + path, "."))
                .redirectError(new File("/dev/null")).start();
        p.getOutputStream().close();
        return new FilterInputStream(p.getInputStream()) {
            @Override public int read() throws IOException { return done(super.read()); }
            @Override public int read(byte[] b, int off, int len) throws IOException { return done(super.read(b, off, len)); }

            private int done(int n) throws IOException {
                if (n >= 0) return n;
                int code = waitFor(p);
                // GNU tar: 1 = 묶는 사이 바뀐 파일이 있음, 2 = 실패
                if (code != 0) throw new ShownFailure(Texts.get(code == 1 ? R.string.ext_made_moving : R.string.ext_made_folder, path));
                return n;
            }

            @Override public void close() throws IOException {
                p.destroy();
                super.close();
            }
        };
    }

    private static int waitFor(Process p) throws IOException {
        try {
            return p.waitFor();
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
            throw new IOException("tar 를 기다리다 멈춤", e);
        }
    }

    /** tar 가 실패했을 때의 사용자 글. tar 의 글(영어 stderr)은 로그에만 (#288) */
    static ShownFailure failed(String what, int code, File log) {
        String t = tail(log);
        Log.w(TAG, what + " — tar 종료 " + code + ": " + t);
        String why = t.contains("No space left") ? FailureText.Reason.SPACE.text()
                : Texts.get(R.string.backup_tar_code, code);
        return new ShownFailure(what + ": " + why);
    }

    /** 로그 끝 몇 줄 (실패 때 로그에 남긴다) */
    @NotShown("앱 로그")
    static String tail(File log) {
        try (RandomAccessFile r = new RandomAccessFile(log, "r")) {
            long start = Math.max(0, r.length() - 600);
            byte[] b = new byte[(int) (r.length() - start)];
            r.seek(start);
            r.readFully(b);
            return new String(b, StandardCharsets.UTF_8).trim().replace('\n', ' ');
        } catch (IOException e) {
            return "(로그 없음)";
        }
    }
}
