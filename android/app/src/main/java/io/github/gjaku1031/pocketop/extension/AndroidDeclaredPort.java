package io.github.gjaku1031.pocketop.extension;

import android.content.Context;

import io.github.gjaku1031.pocketop.guest.GuestFiles;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/** {@link Declared} 의 폰 쪽 */
public final class AndroidDeclaredPort implements Declared.Port {
    private final Context app;

    private AndroidDeclaredPort(Context app) { this.app = app.getApplicationContext(); }

    public static Declared declared(Context app) { return new Declared(new AndroidDeclaredPort(app)); }

    @Override public Map<String, Records.Entry> records() { return phone().with(Records.read(new File(LinuxRuntime.hostHome()))); }
    @Override public PhoneRecords phone() { return new PhoneRecords(new File(app.getFilesDir(), PhoneRecords.DIR)); }
    /** 우분투 데스크탑이 깔려 있다: 테마가 데스크탑도 바꾼다 */
    public static boolean desktop() { return AndroidExtensionPort.ubuntu() == Fit.Ubuntu.DESKTOP; }

    @Override public Fit.Ubuntu ubuntu() { return AndroidExtensionPort.ubuntu(); }
    @Override public File guestRoot() { return LinuxRuntime.root(); }
    @Override public byte[] schema() throws IOException {
        try (InputStream in = app.getAssets().open("extensions/extension-v1.schema.json")) { return GuestFiles.readAll(in); }
    }
}
