package io.github.gjaku1031.pocketop.vt;

/** 로컬 PTY (libpocketopvt.so): /dev/ptmx 를 열고 자식 프로세스를 그 pts 에서 실행한다 */
public final class Pty {
    static { System.loadLibrary("pocketopvt"); }

    /**
     * /dev/ptmx 를 열고 자식 프로세스를 그 pts 에서 띄운다. 자식은 환경을 env 로 갈고 cwd 로 옮긴다 (cwd 가 없으면 /).
     *
     * @param cmd    띄울 프로그램 (PATH 에서 찾는다)
     * @param cwd    자식의 작업 폴더
     * @param args   argv 전체 (argv[0] 포함)
     * @param env    환경 ("K=V")
     * @param pidOut 자식 pid 를 받을 배열 (pidOut[0])
     * @param rows   줄 수
     * @param cols   칸 수
     * @param cw     칸 너비 (픽셀)
     * @param ch     칸 높이 (픽셀)
     * @return 마스터 fd, 열지 못하면 -1
     */
    public static native int create(String cmd, String cwd, String[] args, String[] env, int[] pidOut, int rows, int cols, int cw, int ch);
    /**
     * PTY 의 창 크기를 바꾼다 (자식은 SIGWINCH 를 받는다).
     *
     * @param fd   {@link #create} 가 준 마스터 fd
     * @param rows 줄 수
     * @param cols 칸 수
     * @param cw   칸 너비 (픽셀)
     * @param ch   칸 높이 (픽셀)
     */
    public static native void resize(int fd, int rows, int cols, int cw, int ch);
    /**
     * 자식이 끝날 때까지 막고 기다린다. 메인 스레드에서 부르지 않는다.
     *
     * @param pid {@link #create} 가 준 자식 pid
     * @return 종료 값, 시그널로 끝났으면 −(시그널 번호)
     */
    public static native int waitFor(int pid);
    /**
     * 마스터 fd 를 닫는다.
     *
     * @param fd {@link #create} 가 준 마스터 fd
     */
    public static native void close(int fd);

    private Pty() { }
}
