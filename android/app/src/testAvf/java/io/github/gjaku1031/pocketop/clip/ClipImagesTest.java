package io.github.gjaku1031.pocketop.clip;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.TreeSet;

class ClipImagesTest {
    private static final long BORN = 1_000_000;
    @TempDir File folder;

    private File at(String name, long written) throws IOException {
        File f = new File(folder, name);
        assertEquals(true, f.createNewFile() && f.setLastModified(written));
        return f;
    }

    private Set<String> left() { return new TreeSet<>(Set.of(folder.list())); }

    @Test void 앞의_프로세스가_남긴_그림은_폰의_클립보드가_가리키는_것만_남긴다() throws IOException {
        for (String old : new String[] {"desktop-1-1.png", "desktop-2-1.jpg", "phone-1.png"}) at(old, BORN - 5000);
        at("desktop-3-1.png", BORN + 5000);   // 방금 받아 아직 클립보드에 넣지 않았다
        ClipImages.leave(folder, "desktop-2-1.jpg", null, BORN);
        assertEquals(Set.of("desktop-2-1.jpg", "desktop-3-1.png"), left());
        ClipImages.leave(folder, "", null, BORN);
        assertEquals(Set.of("desktop-3-1.png"), left());
    }

    @Test void 폰에서_다른_것을_복사하면_넣었던_그림을_지운다() throws IOException {
        File shared = at("desktop-3-1.png", BORN + 5000);
        at("phone-4.png", BORN + 6000);
        ClipImages.leave(folder, "desktop-3-1.png", shared, BORN);
        assertEquals(Set.of("desktop-3-1.png", "phone-4.png"), left());
        ClipImages.leave(folder, "", shared, BORN);
        assertEquals(Set.of("phone-4.png"), left());
        ClipImages.leave(new File(folder, "none"), "", null, BORN);
    }
}
