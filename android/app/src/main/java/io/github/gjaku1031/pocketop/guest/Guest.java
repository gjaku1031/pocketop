package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.vt.PtyProcess;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;

/**
 * 우분투에 시키는 일 (docs/avf/DESIGN.md "앱 안의 이음새"). 우분투를 돌리는 방식은 판마다 다르고(지금 판은 앱의 프로세스, avf 판은 가상 머신),
 * 두 판이 함께 쓰는 코드는 이것만 안다. 구현은 앱이 뜰 때 조립({@code EngineParts})이 꽂는다 ({@link #use}).
 * 까는 일은 {@link UbuntuSetup} 이 맡는다.
 */
public interface Guest {
    /** 우분투의 사용자와 그 홈 */
    String USER = "ubuntu", HOME = "/home/" + USER;
    /** 앱과 우분투가 소켓과 작은 파일을 주고받는 우분투 쪽 폴더 */
    String RUN = "/run/pocketop";

    /**
     * 이 프로세스의 우분투.
     *
     * @return 앱이 꽂은 것. 꽂기 전(단위 시험)이면 우분투가 없는 것({@link NoGuest})
     */
    static Guest get() { return GuestParts.guest; }

    /**
     * 우분투를 꽂는다. 앱의 모든 프로세스에서, 다른 것보다 먼저.
     *
     * @param g 이 판의 구현
     */
    static void use(Guest g) { GuestParts.guest = g; }

    // ================= 있는지 =================
    /**
     * 프로그램을 돌릴 수 있는 우분투가 깔려 있는지. 메인 스레드에서 불러도 된다.
     *
     * @return 있으면 true
     */
    boolean available();

    /**
     * 지금 바로 프로그램을 돌릴 수 있는지. 준비가 덜 됐으면 준비하므로 오래 걸릴 수 있다: 뒷 스레드에서.
     *
     * @return 돌릴 수 있으면 true
     */
    boolean ready();

    /**
     * 우분투가 통째로 새것으로 바뀐 횟수. 이 값이 바뀌면 로컬 터미널의 셸을 새 우분투로 다시 띄운다.
     *
     * @return 프로세스가 뜬 뒤 바뀐 횟수 (0 부터)
     */
    int generation();

    /**
     * 어디까지 깔렸는지.
     *
     * @return 지금의 상태
     */
    GuestState state();

    /**
     * 데스크탑이 떠서 답하는지. 멈춘 데스크탑이면 몇 초 걸린다: 뒷 스레드에서.
     *
     * @return 답하면 true
     */
    boolean desktopUp();

    // ================= 돌리기 =================
    /**
     * 프로그램을 띄우고 흐름으로 잇는다.
     *
     * @param c 띄울 것
     * @return 띄운 프로세스
     * @throws IOException 우분투가 없거나 띄우지 못했다
     */
    Process start(GuestCommand c) throws IOException;

    /**
     * 프로그램을 터미널(pty)에서 띄운다. {@link GuestCommand} 의 입출력 돌리기는 보지 않는다. 메인 스레드에서 부르므로 오래 기다리지 않는다.
     *
     * @param c      띄울 것
     * @param cols   칸 수
     * @param rows   줄 수
     * @param xpixel 가로 전체 (픽셀)
     * @param ypixel 세로 전체 (픽셀)
     * @return 띄운 프로세스
     * @throws IOException 우분투가 없거나 띄우지 못했다
     */
    PtyProcess pty(GuestCommand c, int cols, int rows, int xpixel, int ypixel) throws IOException;

    /**
     * 우리가 우분투에 두는 스크립트의 자리.
     *
     * @param name 파일 이름
     * @return 우분투의 절대 경로. 그 우분투에 있는지는 보지 않는다
     */
    String script(String name);

    /**
     * 환경 변수에 이 값을 가진 프로그램과 그것이 낳은 것을 모두 끝낸다. 부모가 먼저 끝나 떨어져 나온 것도 찾는다. 몇 초 걸릴 수 있다: 뒷 스레드에서.
     *
     * @param variable 표시로 쓴 환경 변수
     * @param value    그 값
     */
    void endMarked(String variable, String value);

    /** 우분투의 시간대를 폰의 것으로 맞춘다. 우분투가 없으면 아무것도 하지 않는다. 뒷 스레드에서 */
    void syncTimeZone();

    /**
     * 앱의 프로세스들을 내리기 전에 우분투를 끄고 다 꺼지기를 기다린다: 앱을 종료할 때와 업데이트를 설치하기 전. 한도가 있고, 이미 꺼져 있으면 곧 돌아온다.
     * 뒷 스레드에서. 우분투가 앱의 프로세스로 도는 판은 따로 끌 것이 없어 아무 일도 하지 않는다.
     *
     * @return 어떻게 꺼졌는지 (로그). 따로 끌 것이 없는 판이면 null
     * @throws IOException 한도 안에 다 꺼진 것을 보지 못했다
     */
    default String powerOff() throws IOException { return null; }

    /**
     * 데스크탑을 내리라고 한 뒤, 다 내려갔는지 본다. 아직이면 내려갈 때까지 기다리고, 떠 있지 않으면 곧 돌아온다. 우분투를 켜지는 않는다. 뒷 스레드에서.
     * 데스크탑이 앱의 프로세스로 도는 판은 그 프로세스를 끝내는 것으로 되므로 아무 일도 하지 않는다.
     *
     * @throws IOException 한도 안에 내려간 것을 보지 못했다
     */
    default void closeDesktop() throws IOException { }

    // ================= 받기 =================
    /**
     * 우분투의 프로그램이 이 이름을 부르면 받는다. 프로세스가 사는 동안 받는다: 이름마다 한 번만 부른다.
     *
     * @param tag     로그 태그
     * @param name    이름: {@code pocketop}(명령), {@code camera}, {@code open}(주소 열기)
     * @param handler 연결마다의 스레드에서 부를 것. 돌아오면 연결을 닫는다
     */
    void listen(String tag, String name, GuestStream.Handler handler);

    // ================= 파일 =================
    /**
     * 우분투의 파일 하나를 읽는다. 뒷 스레드에서.
     *
     * @param path 우분투의 절대 경로
     * @param max  이보다 크면 읽지 않는다 (바이트)
     * @param link 링크를 우분투 안에서 따라갈지. false 면 길에 링크가 있는 것을 거절한다: 우분투의 프로그램이 바꿔치기할 수 있는 자리
     * @return 내용, 파일이 없으면 null
     * @throws IOException 너무 크거나 읽지 못했다
     */
    byte[] read(String path, int max, boolean link) throws IOException;

    /**
     * 우분투에 파일 하나를 쓴다. 폴더가 없으면 만들고, 있던 파일은 바꾼다. 뒷 스레드에서.
     *
     * @param path 우분투의 절대 경로
     * @param data 내용
     * @throws IOException 쓰지 못했다
     */
    void write(String path, byte[] data) throws IOException;

    /**
     * 우분투의 경로가 폰의 어느 파일인지. 앱이 그 파일을 바로 열 수 있을 때만 답한다.
     *
     * @param path 우분투의 절대 경로 ({@code ..} 을 정리한 것)
     * @return 폰의 파일(없을 수 있다). 폰에서 바로 열 수 없는 자리면 null: {@link #read}·{@link #write} 로 한다
     */
    File onPhone(String path);

    /**
     * 우분투의 우리 프로그램만 읽을 비밀을 {@link #RUN} 에 둔다.
     *
     * @param name 파일 이름
     * @param data 내용
     * @throws IOException 두지 못했다
     */
    void secret(String name, byte[] data) throws IOException;

    /**
     * 우분투의 우리 프로그램이 {@link #RUN} 에 적어 두는 짧은 글. 기다리지 않는다: 메인 스레드에서 되풀이해 불러도 된다.
     *
     * @param name 파일 이름
     * @return 지금 글, 없으면 null
     */
    String note(String name);

    /**
     * 우분투의 소리 서버를 가리킨 환경에서 bash 한 줄을 돌린다 ({@code pactl …}). 표준 오류는 표준 출력에 섞는다.
     *
     * @param bash 돌릴 한 줄
     * @return 띄운 프로세스
     * @throws IOException 우분투가 없거나 띄우지 못했다
     */
    default Process soundCommand(String bash) throws IOException {
        return start(new GuestCommand("/usr/bin/bash", "-c", bash).mergeError().env("XDG_RUNTIME_DIR", RUN).env("PULSE_SERVER", "unix:" + RUN + "/pulse-native"));
    }

    /**
     * 우분투의 소리 서버가 읽는 마이크 통로를 연다. 받는 쪽이 없으면 기다리지 않고 던진다.
     *
     * @return 쓰는 쪽. 막히지 않게 열려 있고, 부른 쪽이 닫는다
     * @throws IOException 받는 쪽이 없거나 열지 못했다
     */
    FileDescriptor microphone() throws IOException;

    /**
     * 돌린 프로그램의 출력 같은 흐름을 끝까지 읽는다. {@code InputStream.readAllBytes} 는 안드로이드 13 부터다. 닫지 않는다.
     *
     * @param in 읽을 흐름
     * @return 읽은 바이트 모두
     * @throws IOException 읽지 못했다
     */
    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
