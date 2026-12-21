package io.github.gjaku1031.pocketop.shellinput;

import io.github.gjaku1031.pocketop.door.DoorAuth;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 입력 문 (ADR-0037 결정 2): 입력 상주가 127.0.0.1 에 열고, 앱이 붙어 {@link InputWire} 로 말한다. <b>친 키가 지나는 길이다.</b>
 * <p>
 * 누가 붙을 수 있는지는 클립보드 문과 같은 세 가지로 지킨다 ({@link DoorAuth}): 상대 소켓의 uid 가 앱의 것일 때만 말을 섞고,
 * 앱이 Android Keystore 의 키로 서명해 앱임을 보이고, 확인까지 시한이 있다. 서명에 이 문의 이름과 포트를 섞는다:
 * 다른 문에서 엿본 서명을 여기에 쓰지 못한다.
 * <p>
 * 앱과 uid 가 같은 게스트(ADR-0025)는 uid 확인을 지나지만, 서명 키는 keystore2 밖으로 나오지 않아 서명은 하지 못한다 (ADR-0074).
 * 무선 디버깅이 켜진 동안 게스트가 셸을 얻는 길은 남는다: 셸은 문 없이도 입력 장치를 직접 읽는다. 안드로이드 클래스를 쓰지 않는다.
 */
public final class InputDoor {
    /** 상주가 문의 포트를 적는 파일 (셸만 쓰는 폴더, 앱이 읽을 수 있게 0644) */
    public static final String PORT_FILE = "/data/local/tmp/pocketop-input.port";
    /** 끝 숫자: 2 는 HMAC 토큰 → Keystore 서명, 3 은 문 증명을 상주의 제 키로 (ADR-0074). 끝내라고 할 수 있는 앞 판 문은 {@link #LEGACY_HELLO} */
    static final String HELLO = "POCKETOPINPUT3", LEGACY_HELLO = "POCKETOPINPUT1", BIND = "input";

    private InputDoor() { }

    /**
     * 상주 쪽: 붙은 쪽이 앱의 키로 서명하는지 확인한다. 그 뒤로는 {@link InputWire}.
     *
     * @param door 앱의 공개 키와 상주의 제 키
     * @param port 문이 듣는 포트
     * @param in  붙은 소켓에서 읽는 쪽 (시한을 건 것)
     * @param out 붙은 소켓에 쓰는 쪽
     * @return 됐으면 null
     * @throws IOException 줄을 읽거나 쓰지 못했다 (끊김, 시한 넘김)
     */
    public static DoorAuth.Refusal admit(InputStream in, OutputStream out, DoorAuth.Door door, int port) throws IOException {
        return DoorAuth.serve(in, out, door, HELLO, BIND, port);
    }

    /**
     * 앱 쪽: 서명해 앱임을 보인다. 확인 전에는 명령을 보내지 않는다.
     *
     * @param app  앱의 서명 키와 상주의 공개 키
     * @param port 붙은 포트
     * @param in  문에 붙은 소켓에서 읽는 쪽
     * @param out 문에 붙은 소켓에 쓰는 쪽
     * @return 됐으면 null
     * @throws IOException 줄을 읽거나 쓰지 못했다
     */
    public static DoorAuth.Refusal join(InputStream in, OutputStream out, DoorAuth.App app, int port) throws IOException {
        return DoorAuth.join(in, out, app, HELLO, BIND, port);
    }

    /**
     * 앱 쪽: 앞 판(HMAC 토큰)의 입력 상주에게 끝내라고 한다 (ADR-0074 올라오는 폰).
     *
     * @param token 앞 판의 토큰
     * @param in  앞 판 문에 붙은 소켓에서 읽는 쪽
     * @param out 앞 판 문에 붙은 소켓에 쓰는 쪽
     * @return 보냈으면 null
     * @throws IOException 읽거나 쓰지 못했다
     */
    public static DoorAuth.Refusal quitLegacy(InputStream in, OutputStream out, String token) throws IOException {
        DoorAuth.Refusal no = DoorAuth.joinLegacy(in, out, token, LEGACY_HELLO, BIND);
        if (no != null) return no;
        out.write(InputWire.QUIT);
        out.flush();
        return null;
    }
}
