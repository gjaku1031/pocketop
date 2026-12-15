package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 게스트 adb 에 넘길 인자와 출력 읽기 (#242). 출력 문구는 Debian adb 34.0.5 소스와 11-30 VM 실행에서 옮겼다 */
class AdbCommandsTest {
    private final AdbCommands cmd = new AdbCommands("/data/user/0/io.github.gjaku1031.pocketop/files/pacesetter-adb/adb.sock");

    @Test
    void 모든_명령은_유닉스_소켓의_adb_서버를_쓴다() {
        // 기본 TCP 5037 은 폰의 다른 앱도 붙을 수 있어 셸 권한이 샌다
        String sock = "localfilesystem:/data/user/0/io.github.gjaku1031.pocketop/files/pacesetter-adb/adb.sock";
        assertEquals(List.of("-L", sock, "server", "nodaemon"), cmd.server());
        assertEquals(List.of("-L", sock, "kill-server"), cmd.killServer());
        assertEquals(List.of("-L", sock, "pair", "127.0.0.1:41235", "123456"), cmd.pair(41235, "123456"));
        assertEquals(List.of("-L", sock, "connect", "127.0.0.1:37123"), cmd.connect(37123));
        assertEquals(List.of("-L", sock, "-s", "127.0.0.1:37123", "wait-for-device"), cmd.waitForDevice(37123));
        assertEquals(List.of("-L", sock, "-s", "127.0.0.1:37123", "get-state"), cmd.state(37123));
        assertEquals(List.of("-L", sock, "-s", "127.0.0.1:37123", "shell", "sfdo force-pacesetter 4616378849748030981"),
                cmd.shell(37123, "sfdo force-pacesetter 4616378849748030981"));
    }

    @Test
    void connect_출력_붙음() {
        assertEquals(AdbCommands.Connect.CONNECTED, AdbCommands.connect("connected to 127.0.0.1:37123\n"));
        assertEquals(AdbCommands.Connect.CONNECTED, AdbCommands.connect("already connected to 127.0.0.1:37123\n"));
    }

    @Test
    void connect_출력_인증_실패는_페어링_안_됨() {
        assertEquals(AdbCommands.Connect.NOT_PAIRED, AdbCommands.connect("failed to authenticate to 127.0.0.1:37123\n"));
    }

    @Test
    void connect_출력_거절은_포트가_아님() {
        assertEquals(AdbCommands.Connect.REFUSED, AdbCommands.connect("failed to connect to '127.0.0.1:1': Connection refused\n"));
        assertEquals(AdbCommands.Connect.REFUSED, AdbCommands.connect("failed to resolve host: 'x': Name or service not known\n"));
        assertEquals(AdbCommands.Connect.REFUSED, AdbCommands.connect(""));
    }

    @Test
    void connect_출력_TCP_는_붙었는데_끊기면_키를_모름() {
        // #456, 12-07 실기: 포트가 열렸고 VM adb 는 붙는데 Pocketop 키만 거절당했을 때 게스트 adb 의 답 (따옴표·까닭 없음)
        // 한 번만으로는 확정하지 않는다 (PacesetterFlow 가 1초 뒤 한 번 더 본다): 무선 디버깅이 꺼지는 순간·adbd 재시작도 이 꼴일 수 있다
        assertEquals(AdbCommands.Connect.DROPPED, AdbCommands.connect("failed to connect to 127.0.0.1:44577\n"));
    }

    @Test
    void connect_시간_제한은_adb_안의_연결_기다림보다_짧다() {
        // adb 서버는 붙은 뒤 기기가 올라오기를 10초 기다리고, 못 오면 같은 '따옴표 없는' 글을 낸다.
        // 그보다 먼저 우리가 프로세스를 끊어야 그 글이 '기다리다 지침' 이 아니라 'adbd 가 끊음' 만 뜻한다
        assertTrue(PhoneLink.CONNECT_MS < AdbCommands.ADB_WAIT_FOR_CONNECTION_MS,
                PhoneLink.CONNECT_MS + " < " + AdbCommands.ADB_WAIT_FOR_CONNECTION_MS);
    }

    @Test
    void 붙어_둔_연결이_살아_있는지는_get_state_의_답으로() {
        assertTrue(AdbCommands.deviceUp("device\n"));
        assertFalse(AdbCommands.deviceUp("offline\n"));
        assertFalse(AdbCommands.deviceUp("error: device '127.0.0.1:37123' not found\n"));
        assertFalse(AdbCommands.deviceUp(""));
    }

    @Test
    void pair_출력() {
        assertEquals(AdbCommands.Pair.PAIRED, AdbCommands.pair("Successfully paired to 127.0.0.1:41235 [guid=adb-R5CX12345-AbCdEf]\n"));
        assertEquals(AdbCommands.Pair.WRONG_CODE, AdbCommands.pair("Failed: Wrong password or connection was dropped.\n"));
        // 11-30 VM: 닫힌 포트에 pair
        assertEquals(AdbCommands.Pair.FAILED, AdbCommands.pair("error: protocol fault (couldn't read status message): Success\n"));
        assertEquals(AdbCommands.Pair.FAILED, AdbCommands.pair("Failed: Unable to start pairing client.\n"));
    }

    @Test
    void 페어링_입력은_6자리_코드() {
        AdbCommands.PairingInput in = AdbCommands.pairingInput(" 123456 ");
        assertEquals("123456", in.code());
        assertEquals(0, in.port());
    }

    @Test
    void 페어링_입력에_포트를_같이_주면_그_포트로() {
        // 설정의 페어링 창: "IP 주소 및 포트 192.0.2.5:41235", "Wi-Fi 페어링 코드 123456"
        assertEquals(new AdbCommands.PairingInput(41235, "123456"), AdbCommands.pairingInput("41235 123456"));
        assertEquals(new AdbCommands.PairingInput(41235, "123456"), AdbCommands.pairingInput("192.0.2.5:41235 123456"));
        assertEquals(new AdbCommands.PairingInput(41235, "123456"), AdbCommands.pairingInput("123456 41235"));
    }

    @Test
    void 알림_답장의_줄바꿈과_공백은_잘라_받는다() {
        // 11-30 실기: 답장 칸에서 Enter 는 보내기가 아니라 줄바꿈이 들어갔다
        assertEquals(new AdbCommands.PairingInput(41235, "123456"), AdbCommands.pairingInput("41235 123456\n"));
        assertEquals(new AdbCommands.PairingInput(0, "123456"), AdbCommands.pairingInput("\n 123456 \r\n"));
        assertEquals(new AdbCommands.PairingInput(41235, "123456"), AdbCommands.pairingInput("41235\n123456\n"));
    }

    @Test
    void 코드가_없으면_null() {
        assertNull(AdbCommands.pairingInput(""));
        assertNull(AdbCommands.pairingInput("12345"));
        assertNull(AdbCommands.pairingInput("1234567"));
        assertNull(AdbCommands.pairingInput("코드"));
    }

    @Test
    void sfdo_결과() {
        assertTrue(AdbCommands.sfdoOk("forcePacesetter: Operation successful!\n"));
        assertFalse(AdbCommands.sfdoOk("forcePacesetter: Operation failed: Status(-1, EX_SECURITY): 'Permission Denial'\n"));
        assertFalse(AdbCommands.noSfdo(0, "forcePacesetter: Operation successful!\n"));
        assertTrue(AdbCommands.noSfdo(127, "/system/bin/sh: sfdo: inaccessible or not found\n"));
        assertTrue(AdbCommands.noSfdo(1, "/system/bin/sh: sfdo: not found\n"));
    }

    @Test
    void 출력의_끝_줄만_짧게() {
        assertEquals("b · c", AdbCommands.tail("a\nb\n\nc\n", 2));
        assertEquals("", AdbCommands.tail("", 3));
    }

    @Test
    void 끊긴_때는_서버_기록으로_가른다() {
        // 12-12 에 Debian adb 34.0.5 를 가짜 adbd 에 붙여 받은 줄
        String start = "auth.cpp:495 Attempting to TLS handshake\ntls_connection.cpp:223 [client]: Starting adbwifi tls handshake\n";
        assertEquals(AdbCommands.Drop.IN_HANDSHAKE,
                AdbCommands.drop(start + "tls_connection.cpp:282 [client]: Handshake failed in SSL_accept/SSL_connect [invalid library (0)]\nauth.cpp:500 Handshake failed. Kicking transport\n"));
        assertEquals(AdbCommands.Drop.AFTER_HANDSHAKE,
                AdbCommands.drop(start + "tls_connection.cpp:294 [client]: Post-handshake SSL_peek failed [invalid library (0)]\nauth.cpp:500 Handshake failed. Kicking transport\n"));
        assertEquals(AdbCommands.Drop.UNKNOWN, AdbCommands.drop("transport.cpp:1253 connection terminated: read failed\n"));
        assertEquals(AdbCommands.Drop.UNKNOWN, AdbCommands.drop(""));
    }
}
