package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.List;

/**
 * 우분투 트리(linuxfs·그 형제·가져오기 stage)를 통째로 지운다: 셸의 find·chmod·rm 으로 (F-30).
 * Java 로 돌면 안 된다: java.io.File.list() 는 이름을 String 으로 만들다 UTF-8 이 아닌 이름에서 debuggable 빌드의 CheckJNI 가
 * 프로세스째 abort 하고(실기 11-30, 시험 풀기가 앞 시험의 stage 를 지우다 죽음), Path → File 로 바꾸면 그 이름을 잃는다.
 * 쓰기 권한 없는 폴더(0555) 안도 지울 수 있게 폴더만 먼저 u+rwx (-type d: 심볼릭 링크는 건드리지 않는다).
 */
public final class Trees {
    private Trees() { }

    /** 안드로이드는 /system/bin/sh (toybox), 단위 테스트(JVM)는 /bin/sh */
    static String sh() { return new File("/system/bin/sh").exists() ? "/system/bin/sh" : "/bin/sh"; }

    /** 폰의 사용자 파일이 있는 곳 (안드로이드의 진짜 경로). 이 아래는 지우지 않는다 */
    @android.annotation.SuppressLint("SdCardPath")   // 여는 것이 아니라 거절할 이름이다
    private static final List<String> PHONE = List.of("/storage", "/sdcard", "/mnt", "/data/media");

    /**
     * 지금까지 쓴 것을 모두 디스크에 내린다 (셸의 sync). 파일이 수만 개라 하나씩 fsync 할 수 없는 때에. 안 되면 로그만: 하던 일은 이미 됐다.
     */
    public static void flush() {
        try {
            int code = new ProcessBuilder(sh(), "-c", "sync").redirectErrorStream(true).redirectOutput(new File("/dev/null")).start().waitFor();
            if (code != 0) Log.w("Trees", "sync 종료 " + code);
        } catch (IOException e) {
            Log.w("Trees", "sync 를 돌리지 못함", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * f 와 그 아래를 셸로 지운다 (링크는 따라가지 않는다). 없으면 그대로.
     *
     * @param f 지울 것 (얕은 경로와 폰의 사용자 파일은 거절한다)
     * @throws IOException 얕은 경로이거나, 폰의 사용자 파일이거나, 지운 뒤에도 남았다
     */
    public static void removeTree(File f) throws IOException { removeTree(f, PHONE); }

    /**
     * {@link #removeTree(File)} 의 본체 (시험이 폰 폴더의 자리를 고를 수 있게 떼어 냄).
     *
     * @param f     지울 것
     * @param phone 이 아래는 지우지 않는 진짜 경로들
     * @throws IOException {@link #removeTree(File)} 와 같다
     */
    static void removeTree(File f, List<String> phone) throws IOException {
        String path = f.getAbsolutePath();
        // 잘못 부르면 큰일이다: 루트나 얕은 경로는 거절
        if (path.split("/").length < 4) throw new IOException("지울 수 없는 경로: " + path);
        // 지울 것 자신이 폰을 가리키는 링크면 링크만 지워지지만, 가는 길의 폴더가 링크면(사용자가 rootfs 의 폴더를 폰으로 옮겨 이어 둔 것) 폰 안이 지워진다
        String real = new File(f.getAbsoluteFile().getParentFile().getCanonicalFile(), f.getName()).getPath();
        for (String p : phone)
            if (real.equals(p) || real.startsWith(p + "/")) throw new IOException("폰의 사용자 파일이라 지우지 않음: " + path + " → " + real);
        if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return;
        ProcessBuilder pb = new ProcessBuilder(sh(), "-c",
                "find \"$1\" -type d -exec chmod u+rwx {} + 2>/dev/null; rm -rf -- \"$1\"", "pocketop-rm", path);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        p.getOutputStream().close();
        java.io.ByteArrayOutputStream outBuf = new java.io.ByteArrayOutputStream();
        try (java.io.InputStream in = p.getInputStream()) {
            byte[] b = new byte[4096];
            for (int n; (n = in.read(b)) > 0; ) if (outBuf.size() < 4096) outBuf.write(b, 0, n);   // 오류 글 앞부분만
        }
        byte[] out = outBuf.toByteArray();
        int code;
        try {
            code = p.waitFor();
        } catch (InterruptedException e) {
            p.destroy();
            Thread.currentThread().interrupt();
            throw new IOException("지우다 멈춤: " + path, e);
        }
        if (code != 0 || Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            String msg = new String(out, StandardCharsets.UTF_8).trim();
            throw new IOException("지우지 못함 (" + code + "): " + path + (msg.isEmpty() ? "" : " — " + (msg.length() > 300 ? msg.substring(0, 300) : msg)));
        }
    }
}
