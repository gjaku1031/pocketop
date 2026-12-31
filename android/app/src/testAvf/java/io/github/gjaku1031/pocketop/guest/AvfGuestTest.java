package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.io.File;

class AvfGuestTest {
    @Test void 우분투의_폰_폴더만_폰의_파일이다() {
        assertEquals(new File("/storage/emulated/0/Download/a.apk"), AvfGuest.phoneFile("/mnt/phone/Download/a.apk"));
        assertEquals(new File("/storage/emulated/0/Download/a.apk"), AvfGuest.phoneFile("/sdcard/Download/a.apk"));
        assertEquals(new File("/storage/emulated/0"), AvfGuest.phoneFile("/mnt/phone"));
        for (String other : new String[] {"/home/ubuntu/a.apk", "/mnt/phones/a", "/mnt", "/sdcard2/a"}) assertNull(AvfGuest.phoneFile(other), other);
    }
}
