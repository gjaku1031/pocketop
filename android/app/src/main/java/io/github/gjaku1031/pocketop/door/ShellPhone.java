package io.github.gjaku1031.pocketop.door;

import android.system.ErrnoException;
import android.system.Os;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 상주(셸 uid)가 폰에 묻고 시키는 흔한 길: {@code /system/bin} 의 프로그램과 {@code /proc} */
@NotShown("셸 프로세스의 로그")
public final class ShellPhone {
    private static final long EXEC_MS = 8_000;
    private static final int MAX_OUT = 8 << 20, SHORT = 200;

    private ShellPhone() { }

    /**
     * {@code /system/bin} 의 프로그램 하나를 셸 없이 돌린다.
     *
     * @param argv 프로그램 이름과 인자
     * @return 출력 (표준 오류도 섞인다)
     * @throws IOException 띄우지 못했거나 종료 값이 0 이 아니다
     */
    public static String run(String... argv) throws IOException {
        List<String> all = new ArrayList<>(Arrays.asList(argv));
        all.set(0, "/system/bin/" + argv[0]);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int exit = Program.run(new ProcessBuilder(all), EXEC_MS, in -> {
            byte[] buf = new byte[16_384];
            for (int n; (n = in.read(buf)) > 0; ) if (out.size() < MAX_OUT) out.write(buf, 0, n);
        });
        String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
        if (exit != 0) throw new IOException(String.join(" ", argv) + " → " + exit + " " + text.substring(0, Math.min(SHORT, text.length())).trim());
        return text;
    }

    /** @return 지금 도는 프로세스의 번호들 */
    public static String[] pids() {
        String[] all = new File("/proc").list((d, n) -> Character.isDigit(n.charAt(0)));
        return all == null ? new String[0] : all;
    }

    /**
     * 작은 파일 하나 ({@code /proc}, {@code /sys}).
     *
     * @param path 경로
     * @return 앞뒤 빈칸을 뗀 내용
     * @throws IOException 읽지 못했다
     */
    public static String text(String path) throws IOException { return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8).trim(); }

    /**
     * 앱의 메인 프로세스가 도는지. 다른 프로세스는 이름에 {@code :이름} 이 붙어 세지 않는다.
     *
     * @param pkg 앱의 패키지 이름
     * @param uid 앱의 uid
     * @return 돈다
     */
    public static boolean appRuns(String pkg, int uid) {
        for (String pid : pids()) {
            try {
                if (Os.stat("/proc/" + pid).st_uid == uid && text("/proc/" + pid + "/cmdline").split("\0")[0].equals(pkg)) return true;
            } catch (ErrnoException | IOException e) {
                // 보는 사이에 끝난 프로세스다
            }
        }
        return false;
    }
}
