package io.github.gjaku1031.pocketop.clip;

import io.github.gjaku1031.pocketop.connectrace.ClipDoor;
import io.github.gjaku1031.pocketop.connectrace.DoorAuth;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * 셸 uid 의 상주(연결 순간 경주, ADR-0030)에게 글을 넘겨 폰 클립보드에 넣게 한다 (#407, {@link ClipDoor}). 그러면 출처가
 * {@code com.android.shell} 이라 삼성 '복사했어요' 팝업이 뜨지 않는다. 상주가 없으면(경주를 끔·무선 디버깅이 꺼져 상주를 못 띄움)
 * 까닭을 돌려주고, 부른 쪽이 앱 이름으로 넣는다 (팝업이 뜬다). 막히며 돈다: 뒷 스레드에서만.
 */
@NotShown("디버그 인텐트의 답과 로그")
final class ShellClip {
    private static final int CONNECT_MS = 500, READ_MS = 3_000;

    private final java.util.function.Supplier<DoorAuth.App> side;

    /** @param side 앱의 문 서명 키와 경주 상주의 문 토큰 ({@code ConnectRace.clipSide}, ADR-0074) */
    ShellClip(java.util.function.Supplier<DoorAuth.App> side) { this.side = side; }

    /** 넣었으면 null, 아니면 까닭 한 줄 */
    String put(String text, boolean secret) {
        int port;
        try {
            port = Integer.parseInt(new String(Files.readAllBytes(Paths.get(ClipDoor.PORT_FILE)), StandardCharsets.UTF_8).trim());
        } catch (IOException | NumberFormatException | SecurityException e) {
            return "상주의 클립보드 문을 모름 (" + e.getClass().getSimpleName() + ")";
        }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_MS);
            s.setSoTimeout(READ_MS);
            return ClipDoor.send(s.getInputStream(), s.getOutputStream(), side.get(), port, text, secret);
        } catch (IOException | RuntimeException e) {
            // 상주가 죽어 포트가 닫혔다(ConnectException) 등. 예외 글에는 주소만 있지만 이름만 쓴다
            return "상주에 닿지 못함 (" + e.getClass().getSimpleName() + ")";
        }
    }
}
