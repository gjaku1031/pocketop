package io.github.gjaku1031.pocketop.command;

import android.net.LocalSocket;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.GuestSocket;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 게스트 명령 {@code pocketop} 의 문: 유닉스 소켓 {@code files/.wayland-rt/pocketop.sock} = 게스트의 {@code /run/pocketop/pocketop.sock}.
 * 파일 소켓이고 폴더가 앱 전용(0700)이라 Pocketop 의 uid(앱과 게스트 프로그램)만 붙는다 ({@link GuestSocket}).
 * 연결 하나에 명령 하나: 첫 줄 토큰({@link CommandToken}) → 요청 한 줄 → 진행 몇 줄과 끝 한 줄 ({@link Exchange}) → 닫음.
 * 연결마다 읽는 스레드 하나이고 명령도 그 스레드에서 돈다 (사람의 '허용' 을 몇 분 기다릴 수 있다).
 * 화면(Activity)을 붙잡지 않는다: 세션 서비스가 사는 동안 연다.
 */
public final class CommandSocket {
    private static final String TAG = "PocketopCommand";
    /** 한 줄의 상한 (낱말 64개 × 8KB 에 JSON 꼴을 더한 것보다 크게) */
    static final int MAX_LINE = 1 << 20;
    /** 첫 줄(토큰) 글자 수 상한: 토큰을 거치기 전의 연결이 큰 줄로 메모리를 잡지 못하게 */
    static final int MAX_TOKEN_LINE = 128;
    /** 첫 줄과 요청을 기다리는 한도. 게스트 명령은 붙자마자 보낸다 */
    private static final int REQUEST_MS = 10_000;
    /** 거절한 뒤 남은 입력을 비우며 기다리는 한도 (ms): 상대가 요청을 다 보냈으면 바로 끝난다 */
    private static final int DRAIN_MS = 1_000;

    /** 원격 통로의 첫 줄을 받는 문 ({@code remote.RemoteTunnel}) */
    public interface RemoteDoor {
        /**
         * @param first 붙은 쪽이 보낸 첫 줄 (끝 줄바꿈 없음)
         * @return 열린 통로의 토큰이 맞으면 그 통로의 주고받기 (입구 {@link Entrance#REMOTE}), 아니면 null
         */
        Exchange open(String first);
    }

    private final Exchange exchange;
    private volatile RemoteDoor remote;
    private final File token;
    private final CommandToken auth = new CommandToken();
    private final GuestSocket socket;
    private boolean started;

    /**
     * 게스트 명령의 소켓을 만든다. 여는 것은 {@link #start}.
     *
     * @param exchange 게스트 입구의 주고받기
     * @param path     소켓 파일. 토큰 파일은 같은 폴더의 {@code pocketop.token}
     */
    public CommandSocket(Exchange exchange, File path) {
        this.exchange = exchange;
        token = new File(path.getParentFile(), "pocketop.token");
        socket = new GuestSocket(TAG, path, this::connection);
    }

    /**
     * 원격 통로의 문을 단다. 통로는 서버에서 이 소켓으로 ssh 포워딩을 건다: 서버에는 게스트의 토큰이 없고 통로 토큰만 있다.
     * @param door 통로의 첫 줄을 보는 문. null 이면 게스트 토큰만 받는다
     */
    public void remote(RemoteDoor door) { remote = door; }

    /** 소켓을 연다. 여러 번 불러도 된다. 아무 스레드에서나 */
    public synchronized void start() {
        if (started) return;
        started = true;
        try {
            File dir = token.getParentFile();
            if (dir != null) dir.mkdirs();
            auth.write(token);
        } catch (IOException e) {
            Log.w(TAG, "토큰을 쓰지 못함: 게스트 명령이 붙지 못한다", e);
        }
        socket.start();
    }

    private void connection(LocalSocket s) throws IOException {
        OutputStream out = s.getOutputStream();
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8), 65536);
        s.setSoTimeout(REQUEST_MS);
        String first = readLine(in, MAX_TOKEN_LINE);
        RemoteDoor door = remote;
        Exchange ex = auth.check(first) ? exchange : first == null || door == null ? null : door.open(first);
        if (ex == null) {
            Log.w(TAG, "거절: 토큰이 없거나 다름");
            send(out, Exchange.end(null, io.github.gjaku1031.pocketop.command.Reply.fail(
                    io.github.gjaku1031.pocketop.text.Texts.inTerminal(() -> io.github.gjaku1031.pocketop.text.Texts.get(io.github.gjaku1031.pocketop.R.string.cli_bad_token)), Exit.USAGE)));
            drainAfterRefusal(s, in);
            return;
        }
        send(out, CommandToken.OK);
        String request = readLine(in, MAX_LINE);
        if (request == null) return;
        s.setSoTimeout(0);
        ex.handle(request, json -> send(out, json));
    }

    /**
     * 거절 답을 쓴 뒤 닫기 전에: 쓰기 쪽을 닫아(half-close) 답의 끝을 알리고, 아직 읽지 않은 입력(요청 줄)을 조금 비운다.
     * 읽지 않은 입력을 남긴 채 닫으면 상대가 답을 읽기 전에 RST(ECONNRESET)를 받아 끝 코드가 2 대신 5가 될 수 있다.
     */
    private static void drainAfterRefusal(LocalSocket s, BufferedReader in) {
        try {
            s.shutdownOutput();
            s.setSoTimeout(DRAIN_MS);
            char[] buf = new char[4096];
            for (int n, total = 0; total < MAX_LINE && (n = in.read(buf)) >= 0; ) total += n;
        } catch (IOException e) {
            // 상대가 이미 닫았거나 늦다: 그대로 닫는다
        }
    }

    private static void send(OutputStream out, String line) throws IOException {
        byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
        synchronized (out) { out.write(b); out.flush(); }
    }

    /** 한 줄 (끝 줄바꿈 없이). 연결이 끝나면 null, 상한을 넘으면 IOException (그 연결을 끊는다) */
    private static String readLine(BufferedReader in, int max) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int ch; (ch = in.read()) >= 0; ) {
            if (ch == '\n') return sb.toString();
            sb.append((char) ch);
            if (sb.length() > max) throw new IOException("한 줄이 " + max + " 글자를 넘음");
        }
        return sb.length() > 0 ? sb.toString() : null;
    }
}
