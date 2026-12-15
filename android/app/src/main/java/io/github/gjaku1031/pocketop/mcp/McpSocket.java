package io.github.gjaku1031.pocketop.mcp;

import android.net.LocalSocket;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.GuestCaller;
import io.github.gjaku1031.pocketop.guest.GuestSocket;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * MCP 서버의 문: 유닉스 소켓 {@code files/.wayland-rt/mcp.sock} = 게스트의 {@code /run/pocketop/mcp.sock} (#301, ADR-0027).
 * 파일 소켓이고 폴더가 앱 전용(0700)이라 Pocketop 의 uid — Pocketop 과 게스트 프로그램 — 만 붙는다 ({@link GuestSocket}).
 * 첫 줄에서 토큰과, 확장이 띄운 프로그램이 아닌지를 본다 ({@link McpAuth}, ADR-0048). 위험한 명령은 그 뒤에도 폰 모달의 '허용' 이 막는다.
 * 전송은 stdio 와 같은 줄 단위 JSON-RPC (게스트의 다리 pocketop-mcp 가 바이트만 옮긴다). 연결마다 읽는 스레드 하나.
 */
public final class McpSocket {
    static final String TAG = Commands.TAG;
    /** 한 줄의 상한 (도구 인자는 짧다: 큰 것은 게스트 경로로 받는다) */
    static final int MAX_LINE = 1 << 20;

    /** 첫 줄을 기다리는 한도. 다리는 붙자마자 보낸다 */
    private static final int HELLO_MS = 10_000;

    private final McpServer server;
    private final File token;
    /**
     * 서버의 에이전트를 받는다는 표시 (#210). 게스트의 {@code /run/pocketop/mcp-servers}: 서버 연결 확장이 이것을 보고 통로를 연다.
     * 힌트일 뿐이다: 같은 uid 의 게스트 프로그램도 만들 수 있다. 막는 것은 첫 줄마다 보는 {@link #servers} 다
     */
    private final File serversMark;
    /** 서버의 에이전트를 받나 (개발자 옵션의 스위치), 지금 열린 서버의 연결들 */
    private boolean servers;
    private final Set<LocalSocket> serverSockets = new HashSet<>();
    private final McpAuth auth;
    private final GuestSocket socket;
    private boolean started;

    /**
     * @param granted 확장이 띄운 것이지만 써도 되나. 확장이 띄운 프로그램이 붙을 때만 묻는다
     * @param serves  서버의 에이전트를 잇는 확장의 프로그램인가. 첫 줄이 서버 이름을 댈 때만 묻는다 (#210)
     */
    public McpSocket(McpServer server, File path, Predicate<GuestCaller.Callers> granted, Predicate<GuestCaller.Callers> serves) {
        this.server = server;
        auth = new McpAuth(granted, serves);
        token = new File(path.getParentFile(), "mcp.token");
        serversMark = new File(path.getParentFile(), "mcp-servers");
        socket = new GuestSocket(TAG, path, this::connection);
    }

    /** 여러 번 불러도 된다 */
    public synchronized void start() {
        if (started) return;
        started = true;
        try {
            File dir = token.getParentFile();
            if (dir != null) dir.mkdirs();
            auth.write(token);
        } catch (IOException e) {
            Log.w(TAG, "토큰을 쓰지 못함: 다리가 붙지 못한다", e);
        }
        socket.start();
    }

    /**
     * 서버의 에이전트를 받을지 (#210). 끄면 열린 서버의 연결을 그 자리에서 끊는다: 우분투의 Claude 는 그대로다.
     * 표시 파일은 확장에 알리는 것일 뿐이다: 받을지는 첫 줄마다 이 값과 허락을 본다
     */
    public void servers(boolean on) {
        Set<LocalSocket> cut;
        synchronized (this) {
            servers = on;
            cut = on ? Set.of() : new HashSet<>(serverSockets);
        }
        try {
            if (on) Files.write(serversMark.toPath(), "on\n".getBytes(StandardCharsets.US_ASCII));
            else Files.deleteIfExists(serversMark.toPath());
        } catch (IOException e) {
            Log.w(TAG, "서버의 에이전트 표시를 " + (on ? "쓰지" : "지우지") + " 못함", e);
        }
        for (LocalSocket s : cut) {
            try { s.shutdownInput(); s.close(); }
            catch (IOException e) { Log.i(TAG, "서버의 연결을 닫지 못함 (이미 끊김)"); }
        }
        if (!cut.isEmpty()) Log.i(TAG, "서버의 에이전트를 받지 않게 되어 연결 " + cut.size() + "개를 끊음");
    }

    private void connection(LocalSocket s) throws IOException {
        McpServer.Connection conn = null;
        try {
            int pid = s.getPeerCredentials().getPid();
            OutputStream out = s.getOutputStream();
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8), 65536);
            s.setSoTimeout(HELLO_MS);
            McpAuth.Answer a = auth.check(readLine(in), () -> GuestCaller.callers(new File("/proc"), pid, android.os.Process.myPid()));
            if (a.unknown() != null) Log.w(TAG, "누가 띄웠는지 읽지 못함 (토큰은 맞음)", a.unknown());
            if (a.ok() && a.server() != null) {
                synchronized (this) {
                    // 허락을 본 뒤 꺼졌을 수 있다: 끄는 쪽과 같은 자물쇠 안에서 다시 보고, 받으면 끌 때 끊을 목록에 넣는다
                    if (!servers) {
                        Log.w(TAG, "거절: 서버 " + a.server() + " 의 에이전트를 받지 않음");
                        send(out, McpAuth.EXTENSION);
                        return;
                    }
                    serverSockets.add(s);
                }
            }
            send(out, a.line());
            if (!a.ok()) {
                Log.w(TAG, "거절: " + (a.line().equals(McpAuth.EXTENSION) ? "확장이 띄운 프로그램" : "토큰이 없거나 다름"));
                return;
            }
            s.setSoTimeout(0);
            conn = server.connect(a.server(), json -> {
                try {
                    send(out, json);
                } catch (IOException e) {
                    // 다리가 먼저 끊겼다: 읽는 쪽이 곧 끝낸다
                    Log.i(TAG, "보내지 못함 (연결 끊김)");
                }
            });
            Log.i(TAG, "연결됨" + (a.server() == null ? "" : " (서버 " + a.server() + " 의 에이전트)"));
            for (String line; (line = readLine(in)) != null; ) {
                if (!line.isEmpty()) conn.receive(line);
            }
        } finally {
            synchronized (this) { serverSockets.remove(s); }
            if (conn != null) conn.closed();
            Log.i(TAG, "연결 끊김" + (conn != null && conn.server() != null ? " (서버 " + conn.server() + ")" : ""));
        }
    }

    private static void send(OutputStream out, String line) throws IOException {
        byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
        synchronized (out) { out.write(b); out.flush(); }
    }

    /** 한 줄. 연결이 끝나면 null, 상한을 넘으면 IOException (그 연결을 끊는다) */
    private static String readLine(BufferedReader in) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int ch; (ch = in.read()) >= 0; ) {
            if (ch == '\n') return sb.toString().trim();
            sb.append((char) ch);
            if (sb.length() > MAX_LINE) throw new IOException("한 줄이 " + MAX_LINE + " 글자를 넘음");
        }
        return sb.length() > 0 ? sb.toString().trim() : null;
    }
}
