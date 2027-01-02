package io.github.gjaku1031.pocketop.relay;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 게스트에서 도는 프로그램 하나. {@link Process} 라서 {@code ProcessBuilder} 를 쓰던 코드가 그대로 쓴다. 터미널이면 {@link #resize} 와 {@link #signal} 이 더 있다.
 * 출력을 읽지 않으면 (파이프처럼) 프로그램이 쓰다가 멎는다.
 * <p>
 * {@link #resize}, {@link #signal} 과 표준 입력에 쓰고 닫는 것은 부른 스레드에서 소켓에 쓴다. 메인 스레드에서는 부르지 않는다: 안드로이드가
 * {@code NetworkOnMainThreadException} 을 던진다. {@link #destroy} 와 {@link #destroyForcibly} 는 어느 스레드에서나 된다.
 */
public final class RelayProcess extends Process {
    /** 끝 코드를 받기 전에 게스트와 끊겼다 (가상 머신이 죽었거나 {@link #hangUp}). 프로그램의 끝 코드는 0~255 (신호로 죽었으면 128 + 번호) 라 겹치지 않는다 */
    public static final int LOST = -1;

    private static final int SIGHUP = 1;
    private static final int SIGKILL = 9;
    private static final int SIGTERM = 15;

    private final RelayLink link;
    private final long pid;
    private final boolean terminal;
    private final ByteQueue out = new ByteQueue();
    private final ByteQueue err = new ByteQueue();
    private final Input in = new Input();
    private final CountDownLatch done = new CountDownLatch(1);
    private volatile int code = LOST;
    private volatile int signal;

    RelayProcess(RelayLink link, long pid, RelayCommand command) {
        this.link = link;
        this.pid = pid;
        terminal = command.isTerminal();
        if (terminal || command.mergesErrors()) err.end(null);   // 올 것이 없다
        Thread t = new Thread(this::receive, "relay-job");
        t.setDaemon(true);
        t.start();
    }

    private void receive() {
        IOException why = Frames.cut();
        try {
            Frames.Reader r = new Frames.Reader(link.input());
            for (int kind; (kind = r.next()) >= 0; ) {
                if (kind == Frames.STDOUT) out.put(r.body, r.length);
                else if (kind == Frames.STDERR) err.put(r.body, r.length);
                else if (kind == Frames.WINDOW) in.giveBack(Frames.getInt(r.body, 0));
                else if (kind == Frames.EXIT) {
                    code = Frames.getInt(r.body, 0);
                    signal = r.length > 4 ? r.body[4] : 0;
                    why = null;
                    break;
                }
            }
        } catch (IOException e) {
            why = e;
        }
        // 끝 코드를 먼저 알린다: 출력이 끝난 것을 보고 exitValue 를 부르는 코드가 있다
        done.countDown();
        out.end(why);
        err.end(why);
        in.stop();
        closeLink();
    }

    private void closeLink() {
        try {
            link.close();
        } catch (IOException ignored) {
            // 닫기 실패로 바뀌는 것이 없다
        }
    }

    private void send(byte[] frame) throws IOException {
        synchronized (link) {
            link.output().write(frame);
        }
    }

    /**
     * 터미널의 크기를 바꾼다. 게스트의 커널이 앞쪽 프로그램에 SIGWINCH 를 보낸다. 터미널이 아니면 하는 일이 없다.
     *
     * @param cols   칸 수
     * @param rows   줄 수
     * @param xpixel 가로 픽셀, 모르면 0
     * @param ypixel 세로 픽셀, 모르면 0
     */
    public void resize(int cols, int rows, int xpixel, int ypixel) { sendQuietly(Frames.size(cols, rows, xpixel, ypixel)); }

    /**
     * 신호를 보낸다. 터미널이면 앞쪽에서 도는 프로그램(셸에서 돌린 것)이 받고, 아니면 띄운 프로그램과 그 자식이 받는다.
     *
     * @param number 리눅스의 신호 번호 (SIGINT = 2)
     */
    public void signal(int number) { sendQuietly(Frames.frame(Frames.SIGNAL, (byte) number)); }

    /** 이미 끝난 프로그램에 보내는 것은 실패가 아니다 */
    private void sendQuietly(byte[] frame) {
        try {
            send(frame);
        } catch (IOException ignored) {
            // 끊겼으면 receive 가 끝을 알린다
        }
    }

    /**
     * 연결을 바로 끊는다: 터미널 창을 닫은 것과 같다. 프로그램은 SIGHUP 을 받고, 끝 코드는 {@link #LOST} 다.
     * {@link #destroy} 바로 뒤에 부르면 그 신호가 나가기 전에 끊겨 SIGHUP 만 갈 수 있다.
     */
    public void hangUp() {
        spill();
        closeLink();
    }

    /** 끝내기로 한 프로그램의 출력은 아무도 읽지 않을 수 있다. 그래도 끝 코드까지는 받아야 한다 */
    private void spill() {
        out.spill();
        err.spill();
    }

    @Override public OutputStream getOutputStream() { return in; }

    @Override public InputStream getInputStream() { return out; }

    @Override public InputStream getErrorStream() { return err; }

    @Override public int waitFor() throws InterruptedException {
        done.await();
        return code;
    }

    @Override public boolean waitFor(long timeout, TimeUnit unit) throws InterruptedException { return done.await(timeout, unit); }

    @Override public int exitValue() {
        if (isAlive()) throw new IllegalThreadStateException("still running");
        return code;
    }

    @Override public boolean isAlive() { return done.getCount() > 0; }

    /** 끝내 달라고 하고 바로 돌아온다. 띄운 프로그램에게 간다. 대화형 셸은 SIGTERM 을 무시하므로 터미널에는 SIGHUP. 메인 스레드에서 불러도 된다 */
    @Override public void destroy() { end(terminal ? SIGHUP : SIGTERM); }

    /** {@link #destroy} 와 같되 프로그램이 막을 수 없는 SIGKILL 을 보낸다 */
    @Override public Process destroyForcibly() {
        end(SIGKILL);
        return this;
    }

    /**
     * 다른 스레드에서 보낸다. {@link Process#destroy} 는 어느 스레드에서나 부르는데, 안드로이드는 메인 스레드가 소켓을 기다리면
     * {@code NetworkOnMainThreadException} 을 던진다: 데스크탑을 끄다 앱이 죽었다
     */
    private void end(int number) {
        spill();
        if (!isAlive()) return;
        Thread t = new Thread(() -> sendQuietly(Frames.frame(Frames.SIGNAL, (byte) number, (byte) 1)), "relay-end");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 프로그램을 끝낸 신호. 끝 코드로는 스스로 130 으로 끝난 것과 SIGINT 로 죽은 것이 같다.
     *
     * @return 신호 번호. 스스로 끝났거나 아직 돌면 0
     */
    public int endedBy() { return signal; }

    /**
     * 게스트 안의 pid.
     *
     * @return pid
     */
    public long pid() { return pid; }

    @Override public String toString() { return "RelayProcess[pid=" + pid + (isAlive() ? "]" : ", exit=" + code + "]"); }

    /**
     * 프로그램의 표준 입력. 게스트가 쥘 수 있는 만큼만 보내고 기다린다: 프로그램이 입력을 읽지 않아도 뒤따르는 신호와 창 크기가 막히지 않는다.
     */
    private final class Input extends OutputStream {
        private int room = Frames.STDIN_WINDOW;
        private boolean closed;
        private boolean stopped;

        synchronized void giveBack(int n) {
            room += n;
            notifyAll();
        }

        synchronized void stop() {
            stopped = true;
            notifyAll();
        }

        private synchronized int take(int want) throws IOException {
            while (room == 0 && !closed && !stopped) {
                try {
                    wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new java.io.InterruptedIOException();
                }
            }
            if (closed) throw new IOException("stream closed");
            if (stopped) throw new IOException("the program has ended");
            int n = Math.min(want, Math.min(room, Frames.MAX));
            room -= n;
            return n;
        }

        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            java.util.Objects.checkFromIndexSize(off, len, b.length);
            while (len > 0) {
                int n = take(len);
                send(Frames.frame(Frames.STDIN, b, off, n));
                off += n;
                len -= n;
            }
        }

        /** 입력이 끝났음을 알린다. 터미널에는 뜻이 없다: Ctrl+D 는 0x04 를 쓴다 */
        @Override public void close() {
            synchronized (this) {
                if (closed) return;
                closed = true;
                notifyAll();
            }
            sendQuietly(Frames.frame(Frames.END));
        }
    }
}
