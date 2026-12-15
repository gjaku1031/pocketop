package io.github.gjaku1031.pocketop.vt;

/** 로컬 PTY (libpocketopvt.so): /dev/ptmx 를 열고 자식 프로세스를 그 pts 에서 실행한다 */
public final class Pty {
    static { System.loadLibrary("pocketopvt"); }

    /** args 는 argv 전체(argv[0] 포함), env 는 "K=V". 마스터 fd 를 돌려주고 pid 는 pidOut[0] 에 */
    public static native int create(String cmd, String cwd, String[] args, String[] env, int[] pidOut, int rows, int cols, int cw, int ch);
    public static native void resize(int fd, int rows, int cols, int cw, int ch);
    public static native int waitFor(int pid);
    public static native void close(int fd);

    private Pty() { }
}
