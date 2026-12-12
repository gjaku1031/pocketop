package io.github.gjaku1031.pocketop.mcp;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * MCP 서버의 문: 유닉스 소켓 {@code files/.wayland-rt/mcp.sock} = 게스트의 {@code /run/deck/mcp.sock} (#301, ADR-0027).
 * 파일 소켓이고 폴더가 앱 전용(0700)이라 Deck 의 uid — Deck 과 게스트 프로그램 — 만 붙는다. 그래도 붙은 쪽의 uid 를 한 번 더 본다.
 * 인증은 없다: 게스트는 믿는 쪽이고, 위험한 명령은 폰 모달의 '허용' 이 막는다.
 * 전송은 stdio 와 같은 줄 단위 JSON-RPC (게스트의 다리 deck-mcp 가 바이트만 옮긴다). 연결마다 읽는 스레드 하나.
 */
public final class McpSocket {
    static final String TAG = Commands.TAG;
    /** 한 줄의 상한 (도구 인자는 짧다: 큰 것은 게스트 경로로 받는다) */
    static final int MAX_LINE = 1 << 20;

    private final McpServer server;
    private final File path;
    private Thread thread;
    /** 묶은 소켓. 닫히면 듣는 소켓의 파일 설명자도 닫히므로 쥐고 있는다 */
    private LocalSocket bound;

    public McpSocket(McpServer server, File path) { this.server = server; this.path = path; }

    public synchronized void start() {
        if (thread != null) return;
        thread = new Thread(this::serve, "deck-mcp-accept");
        thread.setDaemon(true);
        thread.start();
    }

    private void serve() {
        LocalServerSocket listen;
        try {
            File dir = path.getParentFile();
            if (dir != null) dir.mkdirs();
            // 지난 프로세스가 남긴 소켓 파일: 듣는 쪽이 없으니 지우고 새로 묶는다 (프로세스에 서버는 하나)
            if (path.exists() && !path.delete()) throw new IOException("옛 소켓 파일을 지우지 못함");
            LocalSocket s = bound = new LocalSocket(LocalSocket.SOCKET_STREAM);
            s.bind(new LocalSocketAddress(path.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            // 파일 설명자로 만든 LocalServerSocket 이 listen 을 건다
            listen = new LocalServerSocket(s.getFileDescriptor());
        } catch (IOException e) {
            Log.e(TAG, path + " 소켓을 열지 못함: 게스트의 Claude Code 가 Pocketop 에 닿지 못한다", e);
            return;
        }
        Log.i(TAG, path + " 열림 (게스트의 /run/deck/mcp.sock)");
        while (true) {
            LocalSocket c;
            try {
                c = listen.accept();
            } catch (IOException e) {
                Log.w(TAG, "받기 실패: 1초 쉼", e);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                continue;
            }
            Thread t = new Thread(() -> connection(c), "deck-mcp-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    private void connection(LocalSocket c) {
        McpServer.Connection conn = null;
        try (LocalSocket s = c) {
            int uid = s.getPeerCredentials().getUid();
            if (uid != android.os.Process.myUid()) {
                Log.w(TAG, "다른 uid(" + uid + ")의 연결을 끊음");
                return;
            }
            OutputStream out = s.getOutputStream();
            conn = server.connect(json -> {
                byte[] b = (json + "\n").getBytes(StandardCharsets.UTF_8);
                try {
                    synchronized (out) { out.write(b); out.flush(); }
                } catch (IOException e) {
                    // 다리가 먼저 끊겼다: 읽는 쪽이 곧 끝낸다
                    Log.i(TAG, "보내지 못함 (연결 끊김)");
                }
            });
            Log.i(TAG, "연결됨");
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8), 65536);
            for (String line; (line = readLine(in)) != null; ) {
                if (!line.isEmpty()) conn.receive(line);
            }
        } catch (IOException e) {
            Log.i(TAG, "연결 끝", e);
        } finally {
            if (conn != null) conn.closed();
            Log.i(TAG, "연결 끊김");
        }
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
