package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayDialer;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 폰과 게스트의 클립보드를 잇는다: 메인 프로세스의 클립보드({@code clip.ClipboardHub})와 게스트의 {@code pocketop-clip} 사이에서 글과 그림을 나른다
 * (docs/avf/PROTOCOL.md "세션의 데몬"). 무엇을 넘길지는 양 끝이 정한다. 글은 Binder 에 싣고, 그보다 큰 그림은 앱 폴더의 파일로 두고 이름을 넘긴다.
 * <p>
 * 폰의 것은 데스크탑이 새로 뜨거나 데몬이 다시 뜨면 다시 넣는다: 넣은 것은 데몬과 함께 사라진다. 데스크탑에서 새로 복사하면 그때부터는 넣지 않는다.
 * 무엇을 복사했는지는 로그에 남기지 않는다 (종류와 길이만)
 */
final class DesktopClip implements SessionLink.Daemon, AutoCloseable {
    /** 메인 프로세스에 넘기는 길 */
    interface Phone {
        void text(String text);

        /** 그림. 파일은 폰의 클립보드가 가리키는 동안 있어야 한다: 메인이 지우고, 다음 그림이 오면 여기서도 지운다 */
        void image(File file);
    }

    private static final String TEXT = "text/plain", PNG = "image/png", NONE = "none";
    /** 게스트가 보내는 가장 큰 것. 넘으면 다른 것이 붙은 것이다 (게스트가 먼저 거른다) */
    private static final int MAX = 32 << 20;
    private static final Set<String> IMAGES = Set.of(PNG, "image/jpeg");

    /** 폰의 클립보드에 있는 것 하나 */
    private static final class Item {
        final byte[] text;
        final File image;
        /** 이것을 넣은 데몬 ({@link #daemon}). 아직이면 null */
        String given;

        Item(byte[] text, File image) {
            this.text = text;
            this.image = image;
        }
    }

    private final SessionLink link;
    private final File folder;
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
    private int received;

    /**
     * 아직 붙지 않는다.
     *
     * @param dialer 게스트에 거는 길
     * @param folder 데스크탑에서 복사한 그림을 둘 폴더
     * @param phone  메인 프로세스에 넘기는 길
     */
    DesktopClip(RelayDialer dialer, File folder, Phone phone) {
        this.folder = folder;
        this.phone = phone;
        link = new SessionLink(dialer, "pocketop-clip.sock", "pocketop-clip", this);
    }

    /** 데스크탑이 떠 있나 */
    void up(boolean on) { link.up(on); }

    /** 폰에서 복사한 글을 데스크탑에 */
    void phoneCopied(String text) {
        if (text != null && !text.isEmpty()) hold(new Item(text.getBytes(StandardCharsets.UTF_8), null));
    }

    /** 폰에서 복사한 그림을 데스크탑에. PNG 파일이고, 메인이 지울 때까지 있다 */
    void phoneCopied(File png) { hold(new Item(null, png)); }

    @Override public void close() {
        link.close();
        sender.shutdownNow();
    }

    private void hold(Item i) {
        synchronized (this) { held = i; }
        sender.execute(this::give);
    }

    /** 쥔 것을 이 데몬에 아직 넣지 않았으면 넣는다 */
    private void give() {
        Item i;
        String to;
        synchronized (this) {
            i = held;
            to = daemon;
            if (i == null || to == null || to.equals(i.given)) return;
            if (i.image != null && !i.image.exists()) {   // 폰에서 다른 것을 복사해 메인이 지웠거나, 안드로이드가 캐시를 비웠다
                held = null;
                return;
            }
        }
        if (!link.write(out -> put(i, out))) return;
        synchronized (this) { i.given = to; }
    }

    private static void put(Item i, OutputStream out) throws IOException {
        if (i.text != null) {
            out.write(head(TEXT, i.text.length));
            out.write(i.text);
            Log.i(DesktopCodes.TAG, "클립보드: 폰 → 데스크탑 글 " + i.text.length + "바이트");
            return;
        }
        try (InputStream png = Files.newInputStream(i.image.toPath())) {
            long size = Files.size(i.image.toPath());
            out.write(head(PNG, size));
            byte[] part = new byte[1 << 16];
            for (int n; (n = png.read(part)) >= 0; ) out.write(part, 0, n);
            Log.i(DesktopCodes.TAG, "클립보드: 폰 → 데스크탑 그림 " + size + "바이트");
        }
    }

    private static byte[] head(String type, long size) { return (type + " " + size + "\n").getBytes(StandardCharsets.UTF_8); }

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
        if (IMAGES.contains(type)) {
            phone.image(image(type, in, size));
            Log.i(DesktopCodes.TAG, "클립보드: 데스크탑 → 폰 그림 " + size + "바이트");
            return;
        }
        byte[] data = new byte[size];
        new DataInputStream(in).readFully(data);
        if (type.equals(TEXT)) phone.text(new String(data, StandardCharsets.UTF_8));
        else if (!type.equals(NONE)) Log.w(DesktopCodes.TAG, "클립보드: 모르는 종류 " + size + "바이트를 버림");
    }

    /** 새 파일에 받고 앞의 것들을 지운다 */
    private File image(String type, InputStream in, int size) throws IOException {
        Files.createDirectories(folder.toPath());
        File f = new File(folder, "desktop-" + System.currentTimeMillis() + "-" + ++received + (type.equals(PNG) ? ".png" : ".jpg"));
        try (OutputStream out = Files.newOutputStream(f.toPath())) {
            byte[] part = new byte[1 << 16];
            for (int n, left = size; left > 0; left -= n) {
                n = in.read(part, 0, Math.min(part.length, left));
                if (n < 0) throw new EOFException("the daemon closed the connection");
                out.write(part, 0, n);
            }
        } catch (IOException e) {   // 끊겼거나 폰에 자리가 없다
            f.delete();
            throw e;
        }
        File[] old = folder.listFiles((d, name) -> name.startsWith("desktop-") && !name.equals(f.getName()));
        if (old != null) for (File o : old) o.delete();
        return f;
    }
}
