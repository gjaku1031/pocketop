package io.github.gjaku1031.pocketop.vt;

import android.os.ParcelFileDescriptor;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** 앱의 자식으로 도는 {@link PtyProcess} ({@link Pty}) */
public final class LocalPty extends PtyProcess {
    private static final int HANGUP = 1, KILL = 9;

    private final int pid;
    private final ParcelFileDescriptor master;
    private final FileInputStream in;
    private final FileOutputStream out;
    private final Object reaping = new Object();
    /** 끝 코드. 아직 거두지 않았으면 null. 거둔 번호는 다른 프로그램이 받을 수 있다: 그 뒤로는 신호를 보내지 않는다 */
    private volatile Integer code;
    private volatile boolean closed;

    private LocalPty(int fd, int pid) {
        this.pid = pid;
        master = ParcelFileDescriptor.adoptFd(fd);
        in = new FileInputStream(master.getFileDescriptor());
        out = new FileOutputStream(master.getFileDescriptor());
    }

    /**
     * 프로그램을 새 pty 에서 띄운다.
     *
     * @param cwd    작업 폴더 (폰의 경로)
     * @param argv   띄울 프로그램과 인자
     * @param name   프로그램이 볼 제 이름, 그대로면 null
     * @param env    환경 ("K=V")
     * @param cols   칸 수
     * @param rows   줄 수
     * @param xpixel 가로 전체 (픽셀)
     * @param ypixel 세로 전체 (픽셀)
     * @return 띄운 프로그램
     * @throws IOException pty 를 열지 못했다
     */
    public static LocalPty start(String cwd, String[] argv, String name, String[] env, int cols, int rows, int xpixel, int ypixel) throws IOException {
        String[] args = argv.clone();
        if (name != null) args[0] = name;
        int[] pid = new int[1];
        int fd = Pty.create(argv[0], cwd, args, env, pid, rows, cols, cell(xpixel, cols), cell(ypixel, rows));
        if (fd < 0) throw new IOException("pty 를 열지 못함");
        return new LocalPty(fd, pid[0]);
    }

    /** Pty 는 칸의 크기를 받아 다시 곱한다 */
    private static int cell(int pixels, int count) { return count > 0 ? pixels / count : 0; }

    @Override public void resize(int cols, int rows, int xpixel, int ypixel) {
        if (!closed) Pty.resize(master.getFd(), rows, cols, cell(xpixel, cols), cell(ypixel, rows));
    }

    @Override public void signal(int number) { if (code == null) android.os.Process.sendSignal(pid, number); }

    @Override public OutputStream getOutputStream() { return out; }
    @Override public InputStream getInputStream() { return in; }
    @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }

    @Override public int waitFor() {
        synchronized (reaping) {
            if (code == null) code = Pty.waitFor(pid);
            return code;
        }
    }

    @Override public int exitValue() {
        Integer c = code;
        if (c == null) throw new IllegalThreadStateException("아직 돈다");
        return c;
    }

    @Override public void destroy() { end(HANGUP); }

    @Override public Process destroyForcibly() { end(KILL); return this; }

    private void end(int number) {
        signal(number);
        if (closed) return;
        closed = true;
        try { master.close(); } catch (IOException ignored) { }
    }
}
