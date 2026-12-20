package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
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
 * Java 의 JSON 은 열쇠 차례를 지키지 않아 쓰지 않는다.
 * <p>
 * 앱이 뜰 때 한 번 ({@code PocketopCommands.resumeCut}, 뒷 스레드). 파일에 우리 다리의 경로가 없으면 게스트를 띄우지 않는다.
 * 다 치웠으면(끝 코드 0) 표시를 남겨 다음부터는 보지도 않는다.
 */
public final class OldMcpEntries {
    private static final String TAG = "PocketopLinux";
    private static final String SCRIPT = "mcp-unlink.py";
    /** 옛 판의 다리 경로: 이 글이 파일에 없으면 뺄 것도 없다 */
    private static final String[] BRIDGES = {"/usr/local/bin/pocketop-mcp", "/usr/local/bin/deck-mcp"};
    /** ~/.claude.json 은 대화 기록이 쌓여 수 MB 가 된다. 이보다 크면 읽어 보지 않는다 (치우지 못해도 해는 Claude Code 의 실패 줄뿐) */
    private static final long MAX_BYTES = 64L << 20;
    private static final long WAIT_S = 30;

    private OldMcpEntries() { }

    /**
     * 치울 것이 있을 만하면 게스트에서 치운다. 던지지 않는다 (실패는 로그에만, 다음에 앱이 뜰 때 다시).
     * @param app 앱 Context (assets 와 표시 파일)
     */
    public static void sweep(Context app) {
        File done = new File(app.getFilesDir(), "mcp/claude-unlinked");
        if (done.exists() || !LinuxRuntime.available() || !LinuxRuntime.prepared()) return;
        if (!mentions(new File(LinuxRuntime.hostHome(), ".claude.json"))) return;
        try (InputStream script = app.getAssets().open(SCRIPT)) {
            Process p = LinuxRuntime.process("/usr/bin/python3", "-").redirectErrorStream(true).start();
            try (OutputStream in = p.getOutputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = script.read(buf)) > 0; ) in.write(buf, 0, n);
            }
            try (BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = out.readLine()) != null; ) Log.i(TAG, line);
            }
            if (!p.waitFor(WAIT_S, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                Log.w(TAG, "옛 MCP 항목 치우기가 " + WAIT_S + "초 안에 끝나지 않음");
                return;
            }
            int code = p.exitValue();
            if (code != 0) {
                Log.w(TAG, "옛 MCP 항목 치우기 끝 " + code + " (다음에 다시)");
                return;
            }
            File dir = done.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
            Files.write(done.toPath(), new byte[0]);
        } catch (IOException e) {
            Log.w(TAG, "옛 MCP 항목을 치우지 못함", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * @param claudeJson 게스트 홈의 .claude.json (폰 쪽 경로)
     * @return 파일에 옛 다리의 경로가 적혀 있나. 없거나 너무 크거나 읽지 못하면 false
     */
    static boolean mentions(File claudeJson) {
        try {
            if (!claudeJson.isFile() || claudeJson.length() > MAX_BYTES) return false;
            String text = new String(Files.readAllBytes(claudeJson.toPath()), StandardCharsets.UTF_8);
            for (String b : BRIDGES) if (text.contains(b)) return true;
            return false;
        } catch (IOException e) {
            return false;
        }
    }
}
