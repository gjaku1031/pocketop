package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayDialer;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 폰과 게스트의 클립보드를 잇는다: 메인 프로세스의 클립보드({@code clip.ClipboardHub})와 게스트의 {@code pocketop-clip} 사이에서 글을 나른다
 * (docs/avf/PROTOCOL.md "세션의 데몬"). 무엇을 넘길지는 양 끝이 정한다.
 * <p>
 * 폰의 것은 데스크탑이 새로 뜨거나 데몬이 다시 뜨면 다시 넣는다: 넣은 것은 데몬과 함께 사라진다. 데스크탑에서 새로 복사하면 그때부터는 넣지 않는다.
 * 비밀로 표시된 글은 그 표시와 함께 나르고, 데몬에 한 번 넣으면 잊는다: 다시 뜬 데스크탑에 비밀번호를 되살리지 않는다.
 * 무엇을 복사했는지는 로그에 남기지 않는다 (길이만, 비밀은 길이도)
 */
final class DesktopClip implements SessionLink.Daemon, AutoCloseable {
    /** 메인 프로세스에 넘기는 길 */
    interface Phone {
        /** @param secret 복사한 앱이 비밀로 표시했다 */
        void text(String text, boolean secret);

        /** 넘기지 않는 것(그림, 파일)을 복사했다. 이 프로세스만 새로 떠도 메인이 앞의 글로 그것을 덮지 않게 알린다 */
        void movedOn();
    }

    private static final String TEXT = "text/plain", SECRET = "secret", NONE = "none";
    /** 게스트가 보내는 가장 큰 것. 넘으면 다른 것이 붙은 것이다 (게스트가 먼저 거른다) */
    private static final int MAX = 1 << 20;

    /** 폰의 클립보드에 있는 글 */
    private static final class Item {
        final byte[] text;
        final boolean secret;
        /** 이것을 넣은 데몬 ({@link #daemon}). 아직이면 null */
        String given;

        Item(byte[] text, boolean secret) { this.text = text; this.secret = secret; }
    }

    private final SessionLink link;
    private final Phone phone;
    /** 큰 것을 보내는 동안 메인의 부름(키와 마우스도 같은 줄이다)이 막히지 않게 */
    private final ExecutorService sender = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-clip-out");
        t.setDaemon(true);
        return t;
    });

    // 아래는 모두 this 를 쥐고
    private Item held;
    /** 지금 붙은 데몬. 다시 뜨면 이름이 바뀐다. 붙어 있지 않으면 null */
    private String daemon;

    /**
     * 아직 붙지 않는다.
     *
     * @param dialer 게스트에 거는 길
     * @param phone  메인 프로세스에 넘기는 길
     */
    DesktopClip(RelayDialer dialer, Phone phone) {
        this.phone = phone;
        link = new SessionLink(dialer, "pocketop-clip.sock", "pocketop-clip", this);
    }

    /** 데스크탑이 떠 있나 */
    void up(boolean on) { link.up(on); }

    /** 폰에서 복사한 글을 데스크탑에. secret = 복사한 앱이 비밀로 표시했다 */
    void phoneCopied(String text, boolean secret) {
        if (text == null || text.isEmpty()) return;
        synchronized (this) { held = new Item(text.getBytes(StandardCharsets.UTF_8), secret); }
        sender.execute(this::give);
    }

    @Override public void close() {
        link.close();
        sender.shutdownNow();
    }

    /** 쥔 것을 이 데몬에 아직 넣지 않았으면 넣는다 */
    private void give() {
        Item i;
        String to;
        synchronized (this) {
            i = held;
            to = daemon;
            if (i == null || to == null || to.equals(i.given)) return;
        }
        if (!link.write(out -> {
            out.write(((i.secret ? SECRET : TEXT) + " " + i.text.length + "\n").getBytes(StandardCharsets.UTF_8));
            out.write(i.text);
        })) return;
        Log.i(DesktopCodes.TAG, "클립보드: 폰 → 데스크탑 글 " + (i.secret ? "(비밀)" : i.text.length + "바이트"));
        synchronized (this) {
            i.given = to;
            if (i.secret && held == i) held = null;
        }
    }

    // ================= 데몬이 하는 말 =================
    @Override public void talk(InputStream in) throws IOException {
        String hello = SessionLink.line(in);
        if (!hello.startsWith("run ")) throw new IOException("not the clipboard: " + hello.length() + " bytes");
        synchronized (this) { daemon = hello; }
        sender.execute(this::give);
        while (true) {
            String[] head = SessionLink.line(in).split(" ", 2);
            int size = head.length == 2 && head[1].matches("\\d{1,9}") ? Integer.parseInt(head[1]) : -1;
            if (size < 0 || size > MAX) throw new IOException("unknown clipboard message");
            copied(head[0], in, size);
        }
    }

    @Override public synchronized void lost() { daemon = null; }

    /** 데스크탑에서 복사했다: 폰의 것은 이제 옛것이다 */
    private void copied(String type, InputStream in, int size) throws IOException {
        synchronized (this) { held = null; }
        byte[] data = new byte[size];
        new DataInputStream(in).readFully(data);
        if (type.equals(TEXT) || type.equals(SECRET)) {
            phone.text(new String(data, StandardCharsets.UTF_8), type.equals(SECRET));
            return;
        }
        if (!type.equals(NONE)) Log.w(DesktopCodes.TAG, "클립보드: 모르는 종류 " + size + "바이트를 버림");
        phone.movedOn();
    }
}
