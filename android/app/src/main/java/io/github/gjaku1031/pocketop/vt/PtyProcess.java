package io.github.gjaku1031.pocketop.vt;

/**
 * 터미널(pty)에서 도는 프로그램. 표준 출력과 오류는 {@link #getInputStream} 하나로 온다.
 * {@link #destroy} 는 전화를 끊는 것이다: 프로그램에 SIGHUP 이 가고 흐름이 닫힌다. {@link #waitFor()} 의 답은 끝 코드, 신호로 끝났으면 −(신호 번호)
 */
public abstract class PtyProcess extends Process {
    /** 하위 클래스만 만든다 */
    protected PtyProcess() { }

    /**
     * 창 크기를 바꾼다 (프로그램은 SIGWINCH 를 받는다). 메인 스레드에서 불러도 된다.
     *
     * @param cols   칸 수
     * @param rows   줄 수
     * @param xpixel 가로 전체 (픽셀)
     * @param ypixel 세로 전체 (픽셀)
     */
    public abstract void resize(int cols, int rows, int xpixel, int ypixel);

    /**
     * 신호를 보낸다. 이미 끝났으면 아무것도 하지 않는다. 메인 스레드에서 불러도 된다.
     *
     * @param number 신호 번호 (리눅스)
     */
    public abstract void signal(int number);
}
