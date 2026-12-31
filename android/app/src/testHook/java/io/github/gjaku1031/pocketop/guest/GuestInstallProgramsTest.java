package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.content.Context;
import android.content.ContextWrapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;

/** 우분투를 멈추면 꺼졌다고 알린다: 다시 띄우면 우분투가 새로 켜진 것이다 (기준 화면의 폰 링크가 이것을 본다) */
class GuestInstallProgramsTest {
    @TempDir File files;
    private int off;
    private final Context app = new ContextWrapper(null) {
        @Override public File getFilesDir() { return files; }
    };
    private final GuestInstall gi = new GuestInstall(app, () -> { }, r -> { }, new GuestWork(), () -> off++);

    @Test void 우분투를_멈추면_꺼졌다고_알린다() throws IOException {
        gi.stopGuest(files);
        assertEquals(1, off);
    }
}
