package io.github.gjaku1031.pocketop.pacesetter;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 이 폰의 adbd 를 127.0.0.1 에서 직접 찾기. mDNS 알림이 사라진 폰에서도 무선 디버깅 포트를 안다. 다른 기기의 것은 나올 수 없다.
 * <ul>
 * <li>adbd 는 포트 0 으로 열어 커널이 임시 포트 범위에서 고른다 (AOSP daemon/adb_wifi.cpp). 그 범위만 본다.</li>
 * <li>포트마다 먼저 bind 해 본다: 누가 쓰는 포트만 실패한다. 앱의 connect 는 하나마다 netd 를 거쳐 2만 8천 번이면 길고, bind 는 남의
 *   프로그램에 닿지도 않는다.</li>
 * <li>쓰는 포트에만 붙어 adb 인사(CNXN)를 보낸다. 무선 디버깅의 adbd 는 키를 보기 전에 STLS 로 답한다: 페어링과 상관없이 알아보고,
 *   폰에 '연결됨' 알림도 뜨지 않는다.</li>
 * <li>앱이 우분투 대신 연 포트의 답은 믿지 않는다 ({@link OwnPorts}).</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다 (단위 시험). 막히며 돈다.
 */
final class LocalAdbd {
    private LocalAdbd() { }

    /** 포트 범위 (양 끝 포함) */
    record Range(int first, int last) { }

    /** 리눅스의 기본 임시 포트 범위. 폰도 같았다 (S24U) */
    static final Range DEFAULT_RANGE = new Range(32768, 60999);
    /** 루프백이라 붙는 것은 바로 끝난다. 대기열이 찬 서버에 묶이지 않게만 */
    private static final int CONNECT_MS = 200;
    /** 훑을 때 답을 기다리는 시간: 말이 없는 서버가 여럿일 수 있어 짧게. adbd 는 tailnet 너머에서도 0.1초 안에 답했다 */
    private static final int SCAN_ANSWER_MS = 500;
    /** 포트 하나만 물을 때: 폰이 바빠도 놓치지 않게 길게 */
    private static final int ASK_ANSWER_MS = 2_000;

    private static final int HEAD = 24;
    private static final int CNXN = command("CNXN"), STLS = command("STLS");
    private static final byte[] HELLO = packet(CNXN, 0x01000001, 256 * 1024, "host::\0".getBytes(StandardCharsets.US_ASCII));

    /** 이 포트에서 무선 디버깅의 adbd 가 답하는가 */
    static boolean answers(int port) { return answers(port, ASK_ANSWER_MS); }

    /** 범위에서 무선 디버깅의 adbd 가 답하는 포트들 */
    static List<Integer> scan(Range r) {
        List<Integer> found = new ArrayList<>();
        for (int p = r.first(); p <= r.last(); p++) if (taken(p) && answers(p, SCAN_ANSWER_MS)) found.add(p);
        return found;
    }

    /** 커널의 임시 포트 범위. 앱이 못 읽는 폰이면 기본값 */
    static Range range() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/sys/net/ipv4/ip_local_port_range"))) {
            return range(r.readLine());
        } catch (IOException e) {
            return DEFAULT_RANGE;
        }
    }

    static Range range(String line) {
        try {
            String[] w = line == null ? new String[0] : line.trim().split("\\s+");
            Range r = w.length == 2 ? new Range(Integer.parseInt(w[0]), Integer.parseInt(w[1])) : DEFAULT_RANGE;
            return r.first() >= 1 && r.last() <= 65535 && r.first() <= r.last() ? r : DEFAULT_RANGE;
        } catch (NumberFormatException e) {
            return DEFAULT_RANGE;
        }
    }

    /** 누가 쓰는 포트인가. bind 가 다른 까닭으로 막혀도 참이다: 그때는 붙어 보고 가른다 */
    private static boolean taken(int port) {
        try (Socket s = new Socket()) {
            s.bind(at(port));
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static boolean answers(int port, int waitMs) {
        try (Socket s = new Socket()) {
            s.connect(at(port), CONNECT_MS);
            s.setSoTimeout(waitMs);
            s.getOutputStream().write(HELLO);
            byte[] head = new byte[HEAD];
            int n = 0;
            // 한 바이트씩 흘리는 서버에 묶이지 않게 전체 시간도 본다
            long until = System.nanoTime() + waitMs * 1_000_000L;
            while (n < HEAD) {
                int got = s.getInputStream().read(head, n, HEAD - n);
                if (got < 0 || System.nanoTime() > until) return false;
                n += got;
            }
            ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
            return b.getInt(0) == STLS && b.getInt(20) == ~STLS && OwnPorts.INSTANCE.adbd(port);
        } catch (IOException e) {
            return false;
        }
    }

    private static InetSocketAddress at(int port) throws IOException {
        return new InetSocketAddress(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), port);
    }

    // ================= adb 패킷 =================
    private static int command(String name) {
        return ByteBuffer.wrap(name.getBytes(StandardCharsets.US_ASCII)).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    /** 머리 24바이트(명령, 인자 둘, 길이, 바이트 합, 명령의 뒤집은 값) 뒤에 내용 */
    static byte[] packet(int command, int arg0, int arg1, byte[] data) {
        int sum = 0;
        for (byte d : data) sum += d & 0xff;
        return ByteBuffer.allocate(HEAD + data.length).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(command).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum).putInt(~command).put(data).array();
    }

    /**
     * 훑어도 없었으면 다음 훑기까지 쉬는 시간을 늘린다. 폰 셸은 못 붙는 동안 30초마다 끝없이 다시 찾아, 쉬지 않으면 전지를 쓴다.
     * 처음은 걸기의 다시 걸기({@link PacesetterFlow#RETRY_MS})보다 짧다: 폰을 켠 직후처럼 adbd 가 늦게 뜨는 때를 놓치지 않는다
     */
    static final class Rest {
        static final long FIRST_MS = 4_000, MAX_MS = 5 * 60_000;
        private final long maxMs;
        private long until = Long.MIN_VALUE, next = FIRST_MS;

        Rest() { this(MAX_MS); }

        /** maxMs = 쉬는 시간의 끝 값 (셸에 붙어 보기는 더 길게 쉰다, {@link ShellTries}) */
        Rest(long maxMs) { this.maxMs = maxMs; }

        boolean over(long nowMs) { return nowMs >= until; }

        void scanned(boolean found, long nowMs) {
            if (found) { until = Long.MIN_VALUE; next = FIRST_MS; return; }
            until = nowMs + next;
            next = Math.min(maxMs, next * 2);
        }
    }
}
