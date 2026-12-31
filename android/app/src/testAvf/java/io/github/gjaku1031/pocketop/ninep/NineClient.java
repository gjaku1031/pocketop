package io.github.gjaku1031.pocketop.ninep;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 우분투의 커널 노릇: 요청을 바이트로 만들어 보내고 답을 바이트로 받는다. 서버의 코드({@link Message})를 쓰지 않는다 */
public final class NineClient implements Closeable {
    private final Socket mine, its;
    private final Thread server;
    /** 서버가 알린 뜻밖의 일 */
    public final List<Exception> logged = new CopyOnWriteArrayList<>();
    private final DataInputStream in;

    /** 답 하나 */
    public record Reply(int type, int tag, ByteBuffer body) {
        /** @return 오류 번호, 된 답이면 0 */
        public int errno() { return type == 7 ? body.getInt(0) : 0; }
    }

    public NineClient(Tree tree) throws IOException {
        try (ServerSocket at = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            mine = new Socket(at.getInetAddress(), at.getLocalPort());
            its = at.accept();
        }
        mine.setTcpNoDelay(true);
        its.setTcpNoDelay(true);
        mine.setSoTimeout(20_000);
        in = new DataInputStream(mine.getInputStream());
        NineServer s = new NineServer(tree, its.getInputStream(), its.getOutputStream(), (line, e) -> logged.add(e));
        server = new Thread(s::run);
        server.start();
    }

    /** 요청의 몸: Byte, Short, Integer, Long 은 그 크기로, String 은 길이를 앞에 붙여, byte[] 는 그대로 */
    public static byte[] message(int type, int tag, Object... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Object p : parts) {
            byte[] raw = p instanceof String s ? s.getBytes(StandardCharsets.UTF_8) : p instanceof byte[] b ? b : null;
            if (p instanceof String) number(out, raw.length, 2);
            if (raw != null) out.writeBytes(raw);
            else number(out, ((Number) p).longValue(), p instanceof Byte ? 1 : p instanceof Short ? 2 : p instanceof Integer ? 4 : 8);
        }
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        number(all, out.size() + 7, 4);
        number(all, type, 1);
        number(all, tag, 2);
        all.writeBytes(out.toByteArray());
        return all.toByteArray();
    }

    private static void number(ByteArrayOutputStream out, long v, int bytes) {
        for (int i = 0; i < bytes; i++) out.write((int) (v >> 8 * i));
    }

    public void send(byte[] raw) throws IOException { mine.getOutputStream().write(raw); }

    public Reply reply() throws IOException {
        byte[] head = new byte[7];
        in.readFully(head);
        ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        byte[] body = new byte[h.getInt() - 7];
        int type = h.get() & 0xff, tag = h.getShort() & 0xffff;
        in.readFully(body);
        return new Reply(type, tag, ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN));
    }

    public Reply ask(int type, Object... parts) throws IOException {
        send(message(type, 1, parts));
        return reply();
    }

    /** 인사하고 뿌리를 0번에 건다 */
    public NineClient hello() throws IOException {
        ask(100, 131096, "9P2000.L");
        ask(104, 0, -1, "root", "", 0);
        return this;
    }

    /** 0번에서 걸어 자리를 건다 */
    public Reply walk(int to, String... names) throws IOException {
        Object[] p = new Object[3 + names.length];
        p[0] = 0;
        p[1] = to;
        p[2] = (short) names.length;
        System.arraycopy(names, 0, p, 3, names.length);
        return ask(110, p);
    }

    /** 보내는 쪽만 닫는다 */
    public void hangUp() throws IOException { mine.shutdownOutput(); }

    /** 서버가 스스로 끝나는지 */
    public boolean ended(long ms) throws InterruptedException {
        server.join(ms);
        return !server.isAlive() && its.isClosed();
    }

    @Override public void close() throws IOException {
        mine.close();
        try {
            if (!ended(20_000)) throw new IOException("서버가 끝나지 않음");
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }
}
