package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** 다른 묶음의 시험이 게스트의 폴더를 이 VM 의 tar 로 읽는 길 */
public final class LocalTar {
    private LocalTar() { }

    public static InputStream folder(File folder) throws IOException { return GuestTar.folder(folder.getPath(), GuestTarTest.LOCAL); }
}
