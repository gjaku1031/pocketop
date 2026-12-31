package io.github.gjaku1031.pocketop.backup;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;

/**
 * avf 판의 {@link GuestBackup}: 가상 머신의 우분투. 아직 없음: 백업에는 설정과 앱 파일만 담고, 우분투가 든 백업은 풀기 전에 거절한다
 * (아무것도 바꾸지 않은 때다)
 */
public final class AvfGuestBackup implements GuestBackup {
    private final Context c;

    /**
     * 만든다.
     *
     * @param c 아무 Context
     */
    public AvfGuestBackup(Context c) { this.c = c; }

    @Override public void write(Backup.Writer w, long now, Backup.Progress p) { }
    @Override public long freeBytes() { return UbuntuSetup.get(c).freeBytes(); }
    @Override public boolean leftovers() { return false; }

    @Override public Backup.GuestSink sink(File stage) {
        return new Backup.GuestSink() {
            @Override public OutputStream begin() throws IOException { throw none(); }
            @Override public void end() { }
            @Override public void stop() { }
        };
    }

    @Override public void check(File stage) throws IOException { throw none(); }
    @Override public String adopt(File stage, Relocation move, List<String> left) throws IOException { throw none(); }
    @Override public void swap(File stage) throws IOException { throw none(); }
    @Override public void commit() { }
    @Override public void back() { }
    @Override public void clear() { }
    @Override public List<File> trash() { return List.of(); }

    private static ShownFailure none() { return new ShownFailure(() -> Texts.get(R.string.install_need_ubuntu)); }
}
