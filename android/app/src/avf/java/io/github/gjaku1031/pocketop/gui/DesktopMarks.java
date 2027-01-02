package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayDialer;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 게스트의 입력기가 알려 주는 입력란과 앱 메뉴의 표시를 앱의 {@code files/.wayland-rt} 에 적는다 (docs/avf/PROTOCOL.md "세션의 데몬"). 메인 프로세스가
 * 키마다 읽는 자리이고({@code input.DesktopText}), 지금 판은 게스트가 그 폴더에 바로 적는다. 글자는 다른 이음으로 간다 ({@link ImeLine})
 */
final class DesktopMarks implements SessionLink.Daemon, AutoCloseable {
    private static final String FIELD = "pocketop-ime.active", MENU = "pocketop-ime.menu";

    private final SessionLink link;
    private final Path marks;

    /**
     * 아직 붙지 않는다. 앞 프로세스가 남긴 표시를 지운다.
     *
     * @param dialer 게스트에 거는 길
     * @param marks  표시를 적을 폴더
     */
    DesktopMarks(RelayDialer dialer, File marks) {
        this.marks = marks.toPath();
        lost();
        link = new SessionLink(dialer, ImeLine.SOCKET, "pocketop-ime", this);
    }

    /** 데스크탑이 떠 있나 */
    void up(boolean on) { link.up(on); }

    @Override public void close() { link.close(); }

    @Override public void talk(InputStream in) throws IOException {
        if (!link.write(out -> out.write("W\n".getBytes(StandardCharsets.UTF_8)))) return;
        while (true) {
            String line = SessionLink.line(in);
            if (line.startsWith("a")) mark(FIELD, line.substring(1));
            else if (line.startsWith("m")) mark(MENU, line.substring(1));
            else throw new IOException("not the input method: " + line.length() + " bytes");
        }
    }

    @Override public void lost() {
        mark(FIELD, "");
        mark(MENU, "");
    }

    private void mark(String name, String number) { mark(marks, name, number); }

    /**
     * 메인이 읽는 표시 하나를 적거나 지운다. 메인은 아무 때나 읽으므로 이름을 바꿔 한 번에 놓는다.
     *
     * @param marks 표시를 두는 폴더
     * @param name  파일의 이름
     * @param text  적을 것. 비었으면 지운다
     */
    static void mark(Path marks, String name, String text) {
        try {
            if (text.isEmpty()) {
                Files.deleteIfExists(marks.resolve(name));
                return;
            }
            Files.createDirectories(marks);
            Path part = marks.resolve(name + ".tmp");
            Files.write(part, text.getBytes(StandardCharsets.UTF_8));
            Files.move(part, marks.resolve(name), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "표시 " + name + " 를 적지 못함", e);
        }
    }
}
