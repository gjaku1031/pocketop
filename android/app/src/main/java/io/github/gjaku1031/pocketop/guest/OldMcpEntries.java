package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

/**
 * 옛 판이 우분투의 Claude Code 설정(~/.claude.json)에 넣은 MCP 서버 항목을 치운다 (ADR-0070: MCP 를 없앰).
 * 일은 게스트의 python3 이 한다 (원본 guest/assets/mcp-unlink.py, 우분투에 놓지 않고 표준 입력으로 넘긴다):
 * 옛 판이 쓴 꼴 그대로인 "pocketop"·"deck" 항목만 빼고, 사람이 고친 것과 다른 MCP 서버는 두며 파일의 차례와 다른 값을 지킨다.
 * 고치기 전의 사본을 한 번 남기고, 바꿔 끼우기 전에 디스크에 내려 쓴다. Java 의 JSON 은 열쇠 차례를 지키지 않아 쓰지 않는다.
 * <p>
 * 앱이 뜰 때 ({@code PocketopCommands.resumeCut}, 뒷 스레드). 파일을 흘려 읽어 우리 다리의 경로가 없으면 게스트를 띄우지 않는다.
 * 경로가 없거나, 다 치웠거나, 모르는 꼴이라 두었으면 표시를 남겨 다음부터는 보지도 않는다.
 * 쓰지 못했으면 다음 실행에 다시 하되 앱의 판마다 {@link #MOST} 번까지 ({@code WineFinish} 와 같은 규칙).
 * 로그에는 사용자 홈 아래의 경로·이름을 적지 않는다 (문제 보고에 든다).
 */
public final class OldMcpEntries {
    private static final String TAG = "PocketopLinux";
    private static final String SCRIPT = "mcp-unlink.py";
    /** 옛 판의 다리 경로 (ASCII): 이 글이 파일에 없으면 뺄 것도 없다 */
    static final String[] BRIDGES = {"/usr/local/bin/pocketop-mcp", "/usr/local/bin/deck-mcp"};
    /** 이보다 큰 파일은 게스트의 python 이 통째로 읽기에 무겁다: 경로가 있어도 손대지 않고 표시를 남긴다 (해는 Claude Code 의 실패 줄뿐) */
    static final long MAX_BYTES = 64L << 20;
    /** 앱의 판 하나에서 해 보는 수의 상한 */
    static final int MOST = 3;
    /** 스크립트의 끝 코드: 모르는 꼴이라 손대지 않았다 (다시 해도 같다) */
    static final int LEFT = 2;
    private static final long WAIT_S = 30;

    private OldMcpEntries() { }

    /**
     * 치울 것이 있을 만하면 게스트에서 치운다. 무엇으로도 던지지 않는다: 앱이 뜨는 길이라 실패(메모리 부족 포함)는 로그에만 남긴다.
     * @param app 앱 Context (assets 와 표시 파일)
     */
    public static void sweep(Context app) {
        try {
            run(app);
        } catch (Throwable e) {   // 여기서 죽으면 앱이 켤 때마다 죽는다
            Log.w(TAG, "옛 MCP 항목 치우기 실패: " + e.getClass().getSimpleName());
        }
    }

    private static void run(Context app) throws IOException, InterruptedException {
        File dir = new File(app.getFilesDir(), "mcp"), done = new File(dir, "claude-unlinked"), tries = new File(dir, "claude-unlink-tries");
        if (done.exists() || !LinuxRuntime.available() || !LinuxRuntime.prepared()) return;
        File claude = new File(LinuxRuntime.hostHome(), ".claude.json");
        if (!claude.isFile() || !mentions(claude)) {
            mark(done);
            Log.i(TAG, "옛 MCP 항목 없음 (다시 보지 않음)");
            return;
        }
        if (claude.length() > MAX_BYTES) {
            mark(done);
            Log.i(TAG, "옛 MCP 항목: 파일이 커서 두었음 (다시 보지 않음)");
            return;
        }
        int tried = tries(read(tries), BuildConfig.VERSION_CODE);
        if (tried >= MOST) return;
        write(tries, BuildConfig.VERSION_CODE + " " + (tried + 1));
        int code = unlink(app);
        if (code == 0 || code == LEFT) {
            mark(done);
            Log.i(TAG, "옛 MCP 항목 치우기 끝 " + code + " (다시 보지 않음)");
        } else Log.w(TAG, "옛 MCP 항목 치우기 끝 " + code + " (" + (tried + 1) + "/" + MOST + ", 다음 실행에 다시)");
    }

    /** 게스트의 python3 에 스크립트를 넘겨 돌린다 → 끝 코드 (기다림이 넘치면 -1) */
    private static int unlink(Context app) throws IOException, InterruptedException {
        // -I: 작업 폴더(사용자 홈)의 json.py 같은 것을 싣지 않는다
        Process p = LinuxRuntime.process("/usr/bin/python3", "-I", "-").redirectErrorStream(true).start();
        try (InputStream script = app.getAssets().open(SCRIPT); OutputStream in = p.getOutputStream()) {
            byte[] buf = new byte[8192];
            for (int n; (n = script.read(buf)) > 0; ) in.write(buf, 0, n);
        }
        // 출력은 다른 스레드가 읽는다: 출력이 열린 채 멈춰도 기다림의 상한이 듣게
        Thread reader = new Thread(() -> {
            try (BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = out.readLine()) != null; ) Log.i(TAG, line);
            } catch (IOException e) {
                Log.w(TAG, "옛 MCP 항목 치우기의 출력을 읽지 못함: " + e.getClass().getSimpleName());
            }
        }, "pocketop-mcp-unlink");
        reader.setDaemon(true);
        reader.start();
        if (!p.waitFor(WAIT_S, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            Log.w(TAG, "옛 MCP 항목 치우기가 " + WAIT_S + "초 안에 끝나지 않음");
            return -1;
        }
        reader.join(1000);
        return p.exitValue();
    }

    private static void mark(File done) throws IOException { write(done, ""); }

    private static String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    private static void write(File f, String text) throws IOException {
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException(dir.getName());
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * @param saved   저장한 글 "판 수" (없거나 깨졌으면 null)
     * @param version 지금 앱의 판
     * @return 이 판에서 해 본 수. 판이 다르면 0
     */
    static int tries(String saved, int version) {
        if (saved == null) return 0;
        String[] a = saved.trim().split(" ");
        try {
            return a.length == 2 && Integer.parseInt(a[0]) == version ? Integer.parseInt(a[1]) : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * 파일을 흘려 읽어 옛 다리의 경로가 있는지 본다. 통째로 읽지 않는다: 대화 기록이 쌓인 파일은 수십 MB 다.
     * @param claudeJson 게스트 홈의 .claude.json (폰 쪽 경로)
     * @return 경로가 적혀 있나
     */
    static boolean mentions(File claudeJson) throws IOException {
        try (InputStream in = new FileInputStream(claudeJson)) {
            return mentions(in);
        }
    }

    /**
     * @param in 읽을 것 (닫지 않는다)
     * @return {@link #BRIDGES} 가운데 하나의 바이트가 들어 있나
     */
    static boolean mentions(InputStream in) throws IOException {
        byte[][] needles = new byte[BRIDGES.length][];
        int longest = 0;
        for (int i = 0; i < BRIDGES.length; i++) {
            needles[i] = BRIDGES[i].getBytes(StandardCharsets.US_ASCII);
            longest = Math.max(longest, needles[i].length);
        }
        // 앞 덩어리의 끝(가장 긴 바늘 - 1)을 남겨 덩어리 경계에 걸친 것도 찾는다
        byte[] buf = new byte[8192 + longest];
        int kept = 0;
        for (int n; (n = in.read(buf, kept, buf.length - kept)) > 0; ) {
            int len = kept + n;
            for (byte[] needle : needles) if (indexOf(buf, len, needle)) return true;
            kept = Math.min(longest - 1, len);
            System.arraycopy(buf, len - kept, buf, 0, kept);
        }
        return false;
    }

    private static boolean indexOf(byte[] buf, int len, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= len; i++) {
            for (int j = 0; j < needle.length; j++) if (buf[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }
}
