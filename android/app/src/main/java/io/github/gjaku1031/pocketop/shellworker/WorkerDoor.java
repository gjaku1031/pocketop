package io.github.gjaku1031.pocketop.shellworker;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.ShellFiles;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 일꾼 상주의 문 (ADR-0073): 127.0.0.1 TCP, 연결 하나에 부탁 하나. 서로 확인하는 법은 다른 상주의 문과 같다 ({@link DoorAuth}: 상대 uid,
 * 앱의 Keystore 서명, 시한, ADR-0074). 서명에 섞는 이름과 포트가 달라 다른 문에서 엿본 서명을 쓰지 못한다. 확인한 뒤의 말:
 * <ol>
 * <li>앱 → 부탁 한 줄 ({@link WorkerRequest#line}).</li>
 * <li>상주 → {@code ok <종료 값> <바이트 수>} 줄과 출력(UTF-8), 또는 {@code err <까닭>} 한 줄. 까닭 {@value #LIMIT} 은 횟수를 넘었다는 뜻이다
 *     ({@link WorkerLimits}).</li>
 * </ol>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험이 스트림·루프백 소켓으로 돌린다).
 */
@NotShown("상주의 로그와 문의 말")
public final class WorkerDoor {
    /** 상주가 문의 포트를 적는 파일 (셸만 쓰는 폴더, 앱이 읽을 수 있게 0644) */
    public static final String PORT_FILE = ShellFiles.AT + "worker.port";
    /** 문 인사의 끝 숫자는 동사·답·확인의 꼴을 바꿀 때 올린다 (2: Keystore 서명, 3: 꽂는 순간의 일 넷·상주의 제 키). 숫자가 다른 상주는 인사에서 걸러져(닿지 않음) 모든 일이 셸 길로 간다.
     * 일을 더하기만 할 때는 올리지 않는다: 모르는 상주는 {@code err bad} 로 답하고 나머지 일은 그대로 한다 ({@link WorkerVerb#DEBUG_FLAGS}) */
    static final String HELLO = "POCKETOPWORK3", BIND = "worker";
    /** 앞 판(HMAC 토큰)의 문: 올라온 폰에서 남은 상주를 끝낼 때만 ({@code LegacyResident}) */
    static final String LEGACY_HELLO = "POCKETOPWORK1";
    /** 앱의 서명 키를 쓰지 못해 닿지 못했을 때의 까닭: 상주가 죽었는지 모른다 */
    public static final String NO_KEY = "앱의 서명 키를 쓰지 못함";
    /** 그 포트에서 듣는 것이 없을 때의 까닭: 상주 프로세스가 없다는 확실한 근거다. 닿지 못한 다른 까닭(끊김·시한)은 살아 있어도 난다 */
    public static final String GONE = "닿지 못함 (듣는 것이 없음)";
    /** 앱이 상주에게 묻지도 않았을 때의 까닭의 앞말 ({@code ShellWorker.refusal}): 상주가 죽었다는 뜻이 아니다 */
    static final String WITHHELD = "맡기지 않음";
    /** 횟수를 넘었을 때의 까닭 */
    public static final String LIMIT = "limit";
    /** 모르는 부탁이라는 답 */
    static final String BAD = "bad";
    /**
     * 붙었는데 확인 전에 시한을 넘겼을 때의 까닭: 상주가 앞 일(메모리 정리는 길면 11초)을 하느라 아직 받지 못했다. 죽은 것이 아니므로 닿은 것으로 보고
     * 셸로 다시 하지 않는다 (리뷰 R1). 잇달아 나면 {@code ShellWorker} 가 닿지 않은 것으로 내린다
     */
    public static final String BUSY = "busy";
    /** 출력의 상한 (바이트): SurfaceFlinger 덤프도 수백 KB 안쪽이다 */
    static final int MAX_OUT = 4 << 20;
    /** 확인한 뒤의 부탁 한 줄의 상한 (바이트): 남길 앱의 이름 {@link WorkerRequest#MAX_NAMES} 개가 든다 */
    static final int MAX_REQUEST = 32 << 10;
    /** 앱 쪽 붙기 시한, 답 기다리기 시한 (메모리 정리는 정리 뒤 쉬는 3초와 {@code am} 이, 폰 패널은 지킴이가 켜질 때까지 다시 하는 시간이 들어 길다) */
    static final int CONNECT_MS = 500, READ_MS = 8_000, TRIM_READ_MS = 20_000;

    private WorkerDoor() { }

    /** 상주 쪽: 부탁 하나를 한다 */
    public interface Jobs {
        /**
         * 받은 부탁을 한다 (상주의 문 스레드).
         *
         * @param r {@link WorkerRequest#parse} 가 받아 준 부탁
         * @return 종료 값과 출력
         */
        Done run(WorkerRequest r);
    }

    /**
     * 한 일의 결과.
     *
     * @param exit 프로그램의 종료 값 (돌리지 못했으면 127, 시한을 넘겼으면 124)
     * @param out  출력 (표준 출력과 오류를 합친 것, 상주가 쓰는 글)
     */
    public record Done(int exit, String out) { }

    /**
     * 앱 쪽이 받은 답.
     *
     * @param reached 일꾼 상주와 서로 확인했다. false 면 상주가 없거나 죽었거나 다른 것이다: 부른 쪽은 셸 길로 간다
     * @param exit    종료 값 ({@link #ok} 일 때만 뜻이 있다)
     * @param out     출력 ({@link #ok} 일 때만)
     * @param why     거절·실패의 까닭 (됐으면 null)
     */
    public record Reply(boolean reached, int exit, String out, String why) {
        static Reply unreached(String why) { return new Reply(false, 0, "", why); }

        /**
         * 상주가 부탁을 받아 일을 했는지. 일의 종료 값이 0 이 아니어도 참이다: {@link #exit} 를 따로 본다.
         *
         * @return 상주가 일을 했다
         */
        public boolean ok() { return reached && why == null; }

        /**
         * 앱이 상주를 쓰지 않는 중(무선 디버깅 쓰기 끔, Pocketop 종료 중)이라 묻지 않았는지. 상주가 살았는지는 말하지 않는다.
         *
         * @return 묻지 않았다
         */
        public boolean withheld() { return !reached && why != null && why.startsWith(WITHHELD); }

        /**
         * 상주가 횟수 상한({@link WorkerLimits})에 걸려 거절했는지. 부른 쪽은 셸 길로 가지 않고 기다린다.
         *
         * @return 상주가 횟수를 넘었다며 하지 않았다
         */
        public boolean limited() { return reached && LIMIT.equals(why); }

        /**
         * 상주가 다른 연결을 받는 중이라 거절했는지.
         *
         * @return 상주가 바빠 이번 부탁을 받지 못했다 ({@link #BUSY})
         */
        public boolean busy() { return reached && BUSY.equals(why); }

        /**
         * 상주가 이 부탁을 모르는지: 앱이 새로 깔린 뒤 아직 갈리지 않은 앞 판의 상주다.
         *
         * @return 상주가 모르는 부탁이라고 했다
         */
        public boolean unknown() { return reached && BAD.equals(why); }
    }

    // ================= 상주 쪽 =================
    /**
     * 말을 섞기 전에 상대를 본다: 상대 소켓의 uid 가 앱의 것이 아니면 거절한다 (폰의 다른 앱). 토큰보다 먼저다.
     *
     * @param peerUid 상대 소켓의 uid ({@link DoorAuth#peerUid}, 모르면 음수)
     * @param appUid  앱이 띄울 때 넘긴 제 uid
     * @return 받으면 null, 아니면 로그 한 줄
     */
    public static String admit(int peerUid, int appUid) {
        if (peerUid >= 0 && peerUid == appUid) return null;
        return "거절 — 상대 uid " + (peerUid < 0 ? "모름" : String.valueOf(peerUid)) + " 가 앱(" + appUid + ")이 아님";
    }
    /**
     * 연결 하나를 끝까지: 확인, 부탁 한 줄, 횟수, 일, 답.
     *
     * @param in     붙은 소켓에서 읽는 쪽 (시한을 건 것)
     * @param out    붙은 소켓에 쓰는 쪽
     * @param door   앱의 공개 키와 상주의 제 키
     * @param port   문이 듣는 포트
     * @param jobs   일을 하는 쪽
     * @param limits 횟수 (차례를 쥔 연결 하나만 만진다)
     * @param nowMs  지금 (단조 시계, ms)
     * @param authed 확인이 끝나 부탁을 받은 뒤에 부른다 (일을 하는 동안 시한을 늘린다)
     * @return 로그 한 줄 (출력은 넣지 않는다)
     * @throws IOException 줄을 읽거나 쓰지 못했다 (끊김, 시한 넘김)
     */
    public static String serve(InputStream in, OutputStream out, DoorAuth.Door door, int port, Jobs jobs, WorkerLimits limits, long nowMs,
            Runnable authed) throws IOException {
        DoorAuth.Refusal no = DoorAuth.serve(in, out, door, HELLO, BIND, port);
        if (no == DoorAuth.Refusal.PROOF) return "거절: 앱의 서명이 아님";
        if (no != null) return "거절: 형식이 틀림";
        WorkerRequest r = WorkerRequest.parse(DoorAuth.readLine(in, MAX_REQUEST));
        if (r == null) { DoorAuth.writeLine(out, "err " + BAD); return "거절: 모르는 부탁"; }
        if (!limits.allow(r.verb(), nowMs)) { DoorAuth.writeLine(out, "err " + LIMIT); return "거절: " + r.verb().wire() + " 횟수를 넘음"; }
        authed.run();
        Done d = jobs.run(r);
        byte[] b = d.out().getBytes(StandardCharsets.UTF_8);
        if (b.length > MAX_OUT) { DoorAuth.writeLine(out, "err too-big"); return r.verb().wire() + ": 출력이 너무 큼 (" + b.length + "바이트)"; }
        DoorAuth.writeLine(out, "ok " + d.exit() + " " + b.length);
        out.write(b);
        out.flush();
        return r.verb().wire() + " → 종료 " + d.exit() + ", " + b.length + "바이트";
    }

    // ================= 앱 쪽 =================
    /**
     * 스트림 위에서 부탁 하나 (시험과 {@link #call(int, DoorAuth.App, WorkerRequest)} 가 쓴다).
     *
     * @param app    앱의 서명 키와 상주의 공개 키
     * @param port   붙은 포트
     * @param r      부탁
     * @return 답
     */
    static Reply call(InputStream in, OutputStream out, DoorAuth.App app, int port, WorkerRequest r) throws IOException {
        DoorAuth.Refusal no = DoorAuth.join(in, out, app, HELLO, BIND, port);
        if (no == DoorAuth.Refusal.NOT_DOOR) return Reply.unreached("일꾼 상주가 아닌 것이 답함 (앞 판의 상주일 수 있다)");
        if (no == DoorAuth.Refusal.NO_KEY) return Reply.unreached(NO_KEY);
        if (no != null) return Reply.unreached("일꾼 상주를 확인하지 못함 (다른 것이 포트를 잡았거나 키가 다름)");
        DoorAuth.writeLine(out, r.line());
        String head;
        try {
            head = DoorAuth.readLine(in);
        } catch (IOException e) {
            // 확인은 됐다: 상주가 일하다 시한을 넘겼거나 끝냈다. 같은 일을 셸로 다시 하지 않게 닿은 것으로 본다
            return new Reply(true, 0, "", "답이 끊김 (" + e.getClass().getSimpleName() + ")");
        }
        if (head.startsWith("err ")) return new Reply(true, 0, "", head.substring(4));
        String[] a = head.split(" ");
        if (a.length != 3 || !a[0].equals("ok")) return new Reply(true, 0, "", "모르는 답");
        int exit, n;
        try { exit = Integer.parseInt(a[1]); n = Integer.parseInt(a[2]); }
        catch (NumberFormatException e) { return new Reply(true, 0, "", "모르는 답"); }
        if (n < 0 || n > MAX_OUT) return new Reply(true, 0, "", "답이 너무 큼");
        ByteArrayOutputStream b = new ByteArrayOutputStream(n);
        byte[] buf = new byte[8192];
        while (b.size() < n) {
            int got = in.read(buf, 0, Math.min(buf.length, n - b.size()));
            if (got < 0) return new Reply(true, 0, "", "답 중간에 끊김");
            b.write(buf, 0, got);
        }
        return new Reply(true, exit, b.toString(StandardCharsets.UTF_8.name()), null);
    }

    /**
     * 127.0.0.1 의 그 포트에 붙어 부탁 하나. 막히며 돈다 (뒷 스레드에서만).
     *
     * @param port  상주가 {@link #PORT_FILE} 에 적은 포트 (모르면 -1)
     * @param app    앱의 서명 키와 상주의 공개 키
     * @param r      부탁
     * @return 답. 포트를 모르거나 아무도 듣지 않으면 {@link Reply#reached} 가 false
     */
    public static Reply call(int port, DoorAuth.App app, WorkerRequest r) {
        return call(port, app, r, READ_MS);
    }

    /**
     * {@link #call(int, DoorAuth.App, WorkerRequest)} 의 시한을 정하는 것 (시험이 짧게 쓴다).
     *
     * @param port   포트 (모르면 -1)
     * @param app    앱의 서명 키와 상주의 공개 키
     * @param r      부탁
     * @param readMs 답 기다리기 시한 ({@link WorkerVerb#slow} 인 일은 {@link #TRIM_READ_MS} 와 큰 쪽)
     * @return 답. 붙었는데 확인 전에 시한을 넘기면 {@link Reply#busy}
     */
    static Reply call(int port, DoorAuth.App app, WorkerRequest r, int readMs) {
        if (port <= 0) return Reply.unreached("포트 파일 없음");
        boolean joined = false;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_MS);
            joined = true;
            s.setSoTimeout(r.verb().slow() ? Math.max(readMs, TRIM_READ_MS) : readMs);
            return call(s.getInputStream(), s.getOutputStream(), app, port, r);
        } catch (java.net.SocketTimeoutException e) {
            // 붙었고(누군가 듣는다) 확인 전에 시한: 상주가 앞 연결의 일을 하는 중이다. 확인 뒤의 시한은 위 call 이 따로 다룬다.
            // 붙기 자체의 시한은 닿지 않은 것이다
            return joined ? new Reply(true, 0, "", BUSY) : Reply.unreached("붙기 시한");
        } catch (java.net.ConnectException e) {
            return Reply.unreached(GONE);   // 상주가 죽어 포트가 닫혔다
        } catch (IOException | RuntimeException e) {
            return Reply.unreached("닿지 못함 (" + e.getClass().getSimpleName() + ")");
        }
    }
}
