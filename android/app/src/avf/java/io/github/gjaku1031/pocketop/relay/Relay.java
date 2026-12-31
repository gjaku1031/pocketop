package io.github.gjaku1031.pocketop.relay;

import org.json.JSONObject;

import java.io.IOException;

/**
 * 게스트에 일을 시키는 입구. 부를 때마다 연결을 새로 열므로 상태가 없고 어느 스레드에서 불러도 된다. 연결을 기다리므로 메인 스레드에서는 부르지 않는다.
 * 부팅과 끄기는 {@link RelayControl}, 게스트가 앱을 부르는 것은 {@link RelayCalls} 다.
 */
public final class Relay {
    /** 제어: {@link RelayControl} */
    public static final int CONTROL = 7000;
    /** GPU. relay 가 아니라 게스트의 커널 모듈이 듣는다 */
    public static final int GPU = 7001;
    /** 입력: {@link InputRecord} */
    public static final int INPUT = 7002;
    /** 열기: 이 클래스 */
    public static final int OPEN = 7003;
    /** 부름: {@link RelayCalls} */
    public static final int CALL = 7004;
    /** 폰 파일. 걸어 두고 제어로 {@code mount} 를 부른다 */
    public static final int PHONE_FILES = 7005;

    /** 첫 답을 기다리는 한도 (ms). relay 는 소켓을 기다리더라도 10초 안에 답한다. 넘으면 게스트가 멎은 것이다 */
    static final int ANSWER_MS = 15_000;

    private final RelayDialer dialer;

    /**
     * 아직 붙지 않는다.
     *
     * @param dialer 게스트에 붙는 길
     */
    public Relay(RelayDialer dialer) { this.dialer = dialer; }

    /**
     * 프로그램을 띄운다.
     *
     * @param command 무엇을 어떻게
     * @return 도는 프로그램
     * @throws RelayException 프로그램·폴더·계정이 없거나 권한이 없음
     * @throws IOException    게스트에 붙지 못함
     */
    public RelayProcess start(RelayCommand command) throws IOException {
        RelayLink link = dialer.dial(OPEN);
        return new RelayProcess(link, ask(link, command.head()).optLong("pid"), command);
    }

    /**
     * 게스트의 유닉스 소켓에 붙는다. 받는 쪽에는 그 사용자가 붙은 것으로 보인다.
     *
     * @param path 소켓의 절대 경로. {@code @} 로 시작하면 abstract
     * @param user 붙을 사용자. null 이면 {@code ubuntu}
     * @return 이어진 연결. 닫으면 게스트의 소켓도 닫힌다
     * @throws RelayException 소켓이 없거나 받지 않음
     * @throws IOException    게스트에 붙지 못함
     */
    public RelayLink socket(String path, String user) throws IOException {
        RelayLink link = dialer.dial(OPEN);
        ask(link, Lines.object("open", "socket", "path", path, "user", user));
        return link;
    }

    /**
     * 게스트의 {@code localhost} 포트에 붙는다. IPv4 로 받지 않으면 IPv6 로도 해 본다.
     *
     * @param port TCP 포트
     * @return 이어진 연결. 앱은 보내기만 끝낼 수 없다. 그것이 필요하면 {@link #tcpFramed}
     * @throws RelayException 듣는 것이 없음
     * @throws IOException    게스트에 붙지 못함
     */
    public RelayLink tcp(int port) throws IOException {
        RelayLink link = dialer.dial(OPEN);
        ask(link, Lines.object("open", "tcp", "port", port));
        return link;
    }

    /**
     * {@link #tcp} 와 같되 바이트를 틀에 싸서, 앱이 "나는 다 보냈다" 를 알릴 수 있다. 밖의 연결을 그대로 넘기는 포트 넘기기에 쓴다.
     *
     * @param port TCP 포트
     * @return 이어진 연결. {@code output().close()} 가 보내기만 끝내고, 그 뒤에도 받을 수 있다. 다 쓰면 {@code close()}
     * @throws RelayException 듣는 것이 없음
     * @throws IOException    게스트에 붙지 못함
     */
    public RelayLink tcpFramed(int port) throws IOException { return tcpFramed(port, null, null); }

    /**
     * {@link #tcpFramed(int)} 과 같되, 어느 주소에 붙을지와 받는 프로그램에 보일 주소를 고른다. 밖에서 온 연결이 모두 {@code 127.0.0.1} 로 보이면 sshd 는 비밀번호를
     * 틀린 기계 하나 때문에 모두를 한동안 막는다.
     *
     * @param port TCP 포트
     * @param host 붙을 주소. null 이면 {@code 127.0.0.1}, 안 되면 {@code ::1}
     * @param from {@code 127.0.0.0/8} 의 주소. null 이면 {@code 127.0.0.1}. IPv6 로만 받는 프로그램에는 쓰이지 않는다
     * @return 이어진 연결
     * @throws RelayException 듣는 것이 없음
     * @throws IOException    게스트에 붙지 못함
     */
    public RelayLink tcpFramed(int port, String host, String from) throws IOException {
        RelayLink link = dialer.dial(OPEN);
        ask(link, Lines.object("open", "tcp", "port", port, "host", host, "from", from, "framed", true));
        return new FramedLink(link);
    }

    /**
     * 게스트가 밖으로 거는 길을 바꾼다. 다음에 바꿀 때까지, 앱이 끊겨도 남는다.
     *
     * @param via {@code direct} 바로, {@code app} 부름 {@code net} 으로 앱이 대신, {@code none} 아무 데도
     * @param v4  {@code app} 에서 앱이 IPv4 로 나갈 수 있는지
     * @param v6  {@code app} 에서 앱이 IPv6 로 나갈 수 있는지
     * @throws RelayException 게스트가 길을 바꿀 수 없음 (방화벽이 아직 깔리지 않음)
     * @throws IOException    게스트에 붙지 못함
     */
    public void outgoing(String via, boolean v4, boolean v6) throws IOException {
        try (RelayLink link = dialer.dial(OPEN)) {
            ask(link, Lines.object("open", "net", "via", via, "v4", v4, "v6", v6));
        }
    }

    /**
     * 게스트의 파일.
     *
     * @return 파일을 읽고 쓰는 입구
     */
    public RelayFiles files() { return new RelayFiles(dialer); }

    static JSONObject ask(RelayLink link, JSONObject head) throws IOException { return ask(link, head, ANSWER_MS); }

    /** 머리를 보내고 답을 받는다. 안 되거나 답이 없으면 연결을 닫고 던진다: 부른 쪽은 아직 연결을 받지 못해 닫을 수 없다 */
    static JSONObject ask(RelayLink link, JSONObject head, int answerMs) throws IOException {
        try {
            link.readTimeout(answerMs);
            Lines.write(link.output(), head);
            JSONObject answer = Lines.reply(link.input());
            link.readTimeout(0);
            return answer;
        } catch (IOException | RuntimeException e) {
            link.close();
            throw e;
        }
    }
}
