package io.github.gjaku1031.pocketop.door;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * 앞 판(HMAC 토큰)의 상주를 끝내기 (ADR-0074 올라오는 폰). 앱을 올려도 셸 uid 의 상주는 옛 코드로 계속 돈다. 새 앱은 서명으로 말하고
 * 문의 첫 줄 머리(끝 숫자)가 달라, 옛 상주에게 붙으면 "문이 아님" 으로 보고 셸 길로 간다.
 * <ul>
 * <li>무선 디버깅에 붙으면: 새 상주를 띄운다. 인자가 달라 새것이 옛것을 내린다 ({@link Residents}). 토큰이 필요 없다</li>
 * <li>무선 디버깅이 꺼져 있으면: 끝내라는 말이 있는 상주(입력·일꾼)에게 prefs 에 남은 옛 토큰으로 옛 방식대로 끝내라고 한다 ({@link #retire}).
 *     토큰을 쓰던 판의 클립보드 문에는 그 말이 없다: 경주 상주는 다음에 무선 디버깅에 붙을 때 갈아 끼우고, 그때까지 클립보드는 앱 이름으로 넣는다(팝업이 뜬다)</li>
 * </ul>
 * 옛 토큰은 옛 상주가 없다고 알게 된 뒤({@link Outcome#forget}) 지운다. 안드로이드 클래스를 쓰지 않는다.
 */
@NotShown("로그")
public final class LegacyResident {
    /** 결과 */
    public enum Outcome {
        /** 옛 상주에게 끝내라고 보냈다 */
        QUIT,
        /** 그 포트에 있는 것이 옛 문이 아니다 (새 상주이거나 다른 것) */
        NOT_LEGACY,
        /** 듣는 것이 없다 (포트 파일 없음, 닫힌 포트) */
        NOBODY,
        /** 옛 문이 답했는데 끝내지 못했다 (토큰이 다름, 끊김): 토큰을 남겨 다음에 다시 해 본다 */
        FAILED;

        /**
         * prefs 에 남은 옛 토큰을 지워도 되는지. 끝내지 못했을 때만 남겨 다음에 다시 해 본다.
         *
         * @return 옛 토큰을 지워도 된다
         */
        public boolean forget() { return this != FAILED; }
    }

    /** 옛 상주에게 끝내라는 말 (확인 뒤에 보낸다). 문마다 끝내라는 말의 꼴이 달라 부르는 쪽이 준다 */
    public interface Quit {
        /**
         * 끝내라는 말을 쓴다.
         *
         * @param out 확인을 마친 옛 문의 소켓에 쓰는 쪽
         * @throws IOException 쓰지 못했다
         */
        void send(OutputStream out) throws IOException;
    }

    private static final int CONNECT_MS = 500, READ_MS = 2_000;

    private LegacyResident() { }

    /**
     * 스트림 위에서 (시험).
     *
     * @param token 옛 토큰
     * @param hello 옛 문의 첫 줄 머리
     * @param bind  문의 이름
     * @param quit  끝내라는 말
     * @return 결과
     */
    static Outcome retire(InputStream in, OutputStream out, String token, String hello, String bind, Quit quit) throws IOException {
        DoorAuth.Refusal no = DoorAuth.joinLegacy(in, out, token, hello, bind);
        if (no == DoorAuth.Refusal.NOT_DOOR) return Outcome.NOT_LEGACY;
        if (no != null) return Outcome.FAILED;
        quit.send(out);
        out.flush();
        return Outcome.QUIT;
    }

    /**
     * 127.0.0.1 의 그 포트에 붙어 옛 상주를 끝낸다. 막히며 돈다 (뒷 스레드에서만).
     *
     * @param port  상주가 적은 포트 (모르면 -1)
     * @param token 옛 토큰
     * @param hello 옛 문의 첫 줄 머리
     * @param bind  문의 이름
     * @param quit  끝내라는 말
     * @return 결과
     */
    public static Outcome retire(int port, String token, String hello, String bind, Quit quit) {
        if (port <= 0) return Outcome.NOBODY;
        boolean joined = false;
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_MS);
            joined = true;
            s.setSoTimeout(READ_MS);
            return retire(s.getInputStream(), s.getOutputStream(), token, hello, bind, quit);
        } catch (IOException | RuntimeException e) {
            return joined ? Outcome.FAILED : Outcome.NOBODY;
        }
    }
}
