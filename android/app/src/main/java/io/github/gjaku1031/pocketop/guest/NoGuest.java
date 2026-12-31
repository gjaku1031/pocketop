package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vt.PtyProcess;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;

/** 우분투가 없을 때의 {@link Guest}: 꽂기 전(단위 시험)과, 아직 만들지 않은 판이 쓴다. 돌리는 것은 모두 우분투가 없다며 던진다 */
public class NoGuest implements Guest {
    /** 우분투가 없는 것으로 답하는 것을 만든다 */
    public NoGuest() { }

    @Override public boolean available() { return false; }
    @Override public boolean ready() { return false; }
    @Override public int generation() { return 0; }
    @Override public GuestState state() { return GuestState.NONE; }
    @Override public boolean desktopUp() { return false; }
    @Override public Process start(GuestCommand c) throws IOException { throw none(); }
    @Override public PtyProcess pty(GuestCommand c, int cols, int rows, int xpixel, int ypixel) throws IOException { throw none(); }
    @Override public String script(String name) { return RUN + "/bin/" + name; }
    @Override public void endMarked(String variable, String value) { }
    @Override public void syncTimeZone() { }
    @Override public void listen(String tag, String name, GuestStream.Handler handler) { }
    @Override public byte[] read(String path, int max, boolean link) throws IOException { return null; }
    @Override public void write(String path, byte[] data) throws IOException { throw none(); }
    @Override public File onPhone(String path) { return null; }
    @Override public void secret(String name, byte[] data) throws IOException { }
    @Override public String note(String name) { return null; }
    @Override public FileDescriptor microphone() throws IOException { throw none(); }

    private static ShownFailure none() { return new ShownFailure(Texts.get(R.string.install_need_ubuntu)); }
}
