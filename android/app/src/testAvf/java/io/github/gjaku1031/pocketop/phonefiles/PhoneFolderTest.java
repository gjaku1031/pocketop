package io.github.gjaku1031.pocketop.phonefiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.ninep.NineError;
import io.github.gjaku1031.pocketop.ninep.Tree;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 폰의 파일을 볼 수 없을 때 보이는 폴더. 볼 수 있을 때는 vm/phonefiles/test.sh 가 본다 */
class PhoneFolderTest {
    private final PhoneFolder folder = new PhoneFolder("/none", () -> false, () -> "꺼짐", () -> "못 엶", e -> { });

    @Test void saysWhyInsteadOfLookingEmpty() throws IOException {
        Tree.Node top = folder.root();
        assertEquals(List.of(PhoneFolder.NOTE), top.names(10));
        Tree.Node note = top.child(PhoneFolder.NOTE);
        byte[] want = "꺼짐".getBytes(StandardCharsets.UTF_8), got = new byte[100];
        assertEquals(want.length, note.attr().size());
        assertEquals(want.length, note.open(true, false, false).read(got, 0, 100, 0));
        assertEquals("꺼짐", new String(got, 0, want.length, StandardCharsets.UTF_8));
        assertEquals(0, note.open(true, false, false).read(got, 0, 100, Long.MAX_VALUE));
    }

    /** 여기에 저장한 것은 켠 뒤에 보이지 않으므로 받지 않는다 */
    @Test void nothingCanBeSavedThere() throws IOException {
        Tree.Node top = folder.root();
        for (org.junit.jupiter.api.function.Executable e : new org.junit.jupiter.api.function.Executable[] {
                () -> top.create("a", true, true, false, false), () -> top.mkdir("a"), () -> top.remove(PhoneFolder.NOTE, false),
                () -> top.rename(PhoneFolder.NOTE, top, "a"), () -> top.child(PhoneFolder.NOTE).open(true, true, false),
                () -> top.child(PhoneFolder.NOTE).resize(0)}) {
            assertEquals(NineError.EROFS, assertThrows(NineError.class, e).errno);
        }
    }

    /** 폴더의 이름을 모은 뒤에 껐다. 없다고 답하면 목록이 거기서 끝난 줄 안다 */
    @Test void aNameFromBeforeTheSwitchIsNotGone() {
        assertEquals(NineError.EIO, assertThrows(NineError.class, () -> folder.root().look("IMG_1.jpg")).errno);
    }
}
