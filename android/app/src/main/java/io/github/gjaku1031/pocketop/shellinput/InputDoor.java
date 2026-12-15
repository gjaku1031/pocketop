package io.github.gjaku1031.pocketop.shellinput;

import io.github.gjaku1031.pocketop.connectrace.DoorAuth;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 입력 문 (ADR-0037 결정 2): 입력 상주가 127.0.0.1 에 열고, 앱이 붙어 {@link InputWire} 로 말한다. <b>친 키가 지나는 길이다.</b>
 * <p>
 * 누가 붙을 수 있는지는 클립보드 문과 같은 세 가지로 지킨다 ({@link DoorAuth}): 상대 소켓의 uid 가 앱의 것일 때만 말을 섞고,
 * 양쪽이 토큰을 아는지 서로 확인하고, 확인까지 시한이 있다. 토큰은 클립보드 문의 것과 따로 만들고, 증명에 이 문의 이름을 섞는다:
 * 다른 문에서 주고받은 증명을 여기에 쓰지 못한다.
 * <p>
 * 앱과 uid 가 같은 게스트(ADR-0025)는 막지 못한다. 새로 열리는 것은 없다: 게스트는 이미 이 폰의 셸 권한을 얻을 수 있고, 셸은 문 없이도
 * 입력 장치를 직접 읽는다. 안드로이드 클래스를 쓰지 않는다.
 */
public final class InputDoor {
    /** 상주가 문의 포트를 적는 파일 (셸만 쓰는 폴더, 앱이 읽을 수 있게 0644) */
    public static final String PORT_FILE = "/data/local/tmp/pocketop-input.port";
    static final String HELLO = "POCKETOPINPUT1", BIND = "input";

    private InputDoor() { }

    /** 상주 쪽: 붙은 쪽이 토큰을 아는지 확인하고 나도 증명한다. 됐으면 null. 그 뒤로는 {@link InputWire} */
    public static DoorAuth.Refusal admit(InputStream in, OutputStream out, String token) throws IOException {
        return DoorAuth.serve(in, out, token, HELLO, BIND);
    }

    /** 앱 쪽: 내가 토큰을 아는 것을 보이고 상주도 아는지 확인한다. 됐으면 null. 확인 전에는 명령을 보내지 않는다 */
    public static DoorAuth.Refusal join(InputStream in, OutputStream out, String token) throws IOException {
        return DoorAuth.join(in, out, token, HELLO, BIND);
    }
}
