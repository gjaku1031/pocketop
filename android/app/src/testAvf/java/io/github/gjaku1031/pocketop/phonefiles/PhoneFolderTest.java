package io.github.gjaku1031.pocketop.phonefiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.ninep.NineError;
import io.github.gjaku1031.pocketop.ninep.Tree;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** 꺼져 있을 때의 폴더. 켜져 있을 때와 저장소를 못 열 때는 vm/phonefiles/test.sh 가 본다 */
class PhoneFolderTest {
    private final PhoneFolder folder = new PhoneFolder("/none", () -> false, e -> { throw new AssertionError(e); });

    /** 비었거나 없다고 답하면 백업하는 프로그램이 폰의 파일이 지워진 줄 안다 */
    @Test void whenOffEverythingIsRefusedAndNothingLooksEmpty() {
        Tree.Node top = folder.root();
        assertEquals(Tree.Kind.DIR, top.kind());
        for (Executable e : new Executable[] {top::enter, () -> top.names(10), () -> top.look("IMG_1.jpg"), () -> top.child("DCIM"), folder::space,
                () -> top.create("a", true, true, false, false), () -> top.mkdir("a"), () -> top.remove("a", false), () -> top.rename("a", top, "b")}) {
            assertEquals(NineError.EACCES, assertThrows(NineError.class, e).errno);
        }
    }

    /** 이것이 오류면 붙일 수 없다 */
    @Test void itIsStillAFolder() throws Exception { assertEquals(Tree.Kind.DIR, folder.root().attr().kind()); }
}
