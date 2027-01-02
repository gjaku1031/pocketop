package io.github.gjaku1031.pocketop.relay;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 제어 연결. 가상 머신이 켜진 동안 하나를 쥔다: 새로 걸면 앞의 것은 게스트가 끊는다.
 * 이것이 붙으면 게스트가 켜진 것이다. 요청은 여러 스레드에서 겹쳐 해도 된다.
 */
public final class RelayControl implements Closeable {
    /** 이 앱이 아는 규약의 판. 게스트의 {@code vm/relay/control.go} 와 같이 올린다 */
    public static final int PROTOCOL = 1;

    /**
     * 게스트가 알리는 것을 듣는 쪽. 제어 연결의 읽는 스레드에서 불리므로 오래 붙잡지 않는다.
     * <b>여기서 {@link #ask}·{@link #powerOff}·{@link #setClock} 을 부르지 않는다</b>: 답을 읽을 스레드가 바로 이 스레드라 한도까지 멎는다.
     * 물을 것이 있으면 다른 스레드에 맡긴다.
     */
    public interface Listener {
        /**
         * 게스트의 상태가 바뀌었다. 이름마다 마지막 것이 지금의 상태다: 붙자마자 지금까지의 것을 한 번씩 받고, 바쁜 사이의 것은 합쳐진다.
         *
         * @param name  이름 ({@code boot}, {@code install}, {@code ports} …)
         * @param event 사건의 모든 칸 ({@code event} 포함)
         */
        void event(String name, JSONObject event);

        /** 연결이 끊겼다: 게스트가 꺼졌거나 다른 연결이 이것을 밀어냈다. 한 번만 */
        void closed();
    }

    private final RelayLink link;
    private final InputStream in;
    private final Listener listener;
    private final JSONObject hello;
    private final Map<Long, CompletableFuture<JSONObject>> waiting = new HashMap<>();
    private long nextId = 1;
    private boolean lost;

    private RelayControl(RelayLink link, InputStream in, JSONObject hello, Listener listener) {
        this.link = link;
        this.in = in;
        this.hello = hello;
        this.listener = listener;
    }

    /**
     * 붙어서 서로의 판을 주고받는다.
     *
     * @param dialer   게스트에 붙는 길
     * @param app      앱의 판 (게스트의 로그용)
     * @param listener 사건을 들을 쪽
     * @return 붙은 연결. 판이 다르면({@link #sameProtocol}) {@link #powerOff} 만 된다
     * @throws IOException 게스트가 아직 없거나, 받고도 답하지 않음
     */
    public static RelayControl connect(RelayDialer dialer, String app, Listener listener) throws IOException {
        RelayLink link = dialer.dial(Relay.CONTROL);
        try {
            link.readTimeout(Relay.ANSWER_MS);
            Lines.write(link.output(), Lines.object("hello", Lines.object("proto", PROTOCOL, "app", app)));
            InputStream in = new BufferedInputStream(link.input(), 16 << 10);
            JSONObject hello = Lines.read(in).optJSONObject("hello");
            if (hello == null) throw new IOException("the first line is not a hello");
            link.readTimeout(0);
            RelayControl c = new RelayControl(link, in, hello, listener);
            Thread t = new Thread(c::receive, "relay-control");
            t.setDaemon(true);
            t.start();
            return c;
        } catch (IOException | RuntimeException e) {
            link.close();
            throw e;
        }
    }

    /**
     * 게스트의 규약 판이 앱의 것과 같은지. 앱만 갱신되고 가상 머신은 옛것이 도는 동안 다를 수 있다.
     *
     * @return 같으면 true
     */
    public boolean sameProtocol() { return hello.optInt("proto") == PROTOCOL; }

    /**
     * 답하는 것이 디스크의 우분투인지. 깔거나 디스크를 살피는 동안에는 initrd 가 답하고, 그것은 곧 제 파일을 모두 지우며 우분투로 넘어간다.
     *
     * @return 우분투가 스스로 그렇다고 했을 때만 true
     */
    public boolean inUbuntu() { return Boolean.TRUE.equals(hello.opt("ubuntu")); }

    /**
     * 이번 부팅의 이름. 게스트가 다시 켜졌는지 견준다.
     *
     * @return 리눅스의 boot id
     */
    public String bootId() { return hello.optString("boot"); }

    /**
     * 요청 하나를 하고 답을 기다린다.
     *
     * @param what      요청의 이름 ({@code status}, {@code grow} …)
     * @param fields    더 줄 칸. 없으면 null
     * @param timeoutMs 기다릴 한도
     * @return 답의 모든 칸
     * @throws RelayException         게스트가 안 된다고 답함
     * @throws SocketTimeoutException 한도 안에 답이 없음. 연결은 그대로 쓴다
     * @throws IOException            끊김
     */
    public JSONObject ask(String what, JSONObject fields, long timeoutMs) throws IOException {
        CompletableFuture<JSONObject> answer = new CompletableFuture<>();
        long id;
        synchronized (this) {
            if (lost) throw Frames.cut();
            id = nextId++;
            waiting.put(id, answer);
        }
        try {
            JSONObject q = fields == null ? new JSONObject() : new JSONObject(fields.toString());
            q.put("id", id).put("do", what);
            synchronized (link) {
                Lines.write(link.output(), q);
            }
            return Lines.checked(answer.get(timeoutMs, TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            throw new SocketTimeoutException(what + ": no answer in " + timeoutMs + " ms");
        } catch (ExecutionException e) {
            throw new IOException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException(what);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        } finally {
            synchronized (this) {
                waiting.remove(id);
            }
        }
    }

    /**
     * 게스트를 정상으로 끈다. 답은 "끄기 시작함" 이고, 다 꺼지면 가상 머신이 스스로 멈춘다.
     *
     * @param force     서비스가 끝나기를 기다리지 않고 디스크만 맞추고 끌지
     * @param timeoutMs 답을 기다릴 한도
     * @throws IOException 답이 없음
     */
    public void powerOff(boolean force, long timeoutMs) throws IOException { ask("poweroff", Lines.object("force", force), timeoutMs); }

    /**
     * 게스트의 시계를 폰의 지금으로 맞춘다. 폰이 자는 동안 게스트의 시계는 서 있다.
     *
     * @param timeoutMs 답을 기다릴 한도
     * @return 맞추기 전에 게스트가 빨랐던 만큼 (ms, 늦었으면 음수)
     * @throws IOException 안 됨
     */
    public long setClock(long timeoutMs) throws IOException {
        return ask("time", Lines.object("ms", System.currentTimeMillis()), timeoutMs).optLong("offset_ms");
    }

    private void receive() {
        try {
            while (true) {
                JSONObject line = Lines.read(in);
                if (line.has("event")) {
                    listener.event(line.optString("event"), line);
                    continue;
                }
                CompletableFuture<JSONObject> answer;
                synchronized (this) {
                    answer = waiting.get(line.optLong("id"));
                }
                if (answer != null) answer.complete(line);   // 없으면 기다리다 만 요청의 늦은 답
            }
        } catch (IOException | RuntimeException e) {   // 듣는 쪽이 던져도 이 프로세스가 죽으면 가상 머신까지 꺼진다: 끊고 새로 붙게 한다
            synchronized (this) {
                lost = true;
                for (CompletableFuture<JSONObject> a : waiting.values()) a.completeExceptionally(e);
            }
        }
        try {
            link.close();
        } catch (IOException ignored) {
            // 이미 끊긴 연결이다
        }
        listener.closed();
    }

    /** 연결만 끊는다. 게스트는 계속 돈다 */
    @Override public void close() throws IOException { link.close(); }
}
