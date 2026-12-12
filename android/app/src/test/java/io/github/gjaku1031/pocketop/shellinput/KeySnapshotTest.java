package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.BitSet;

/** 지금 눌린 키를 getevent -p 의 글에서 읽기 (ADR-0037 결정 5) */
class KeySnapshotTest {
    private static BitSet keys(int... codes) {
        BitSet b = new BitSet();
        for (int c : codes) b.set(c);
        return b;
    }

    @Test void 별표가_붙은_키가_눌린_키다() {
        String text = "add device 1: /dev/input/event7\n"
                + "  name:     \"Lab Keyboard\"\n"
                + "  events:\n"
                + "    KEY (0001): 0001  0002  0003  0004  0005  0006  0007  0008 \n"
                + "                0009  000a  001d* 001e  001f  0020  0021  0022 \n"
                + "                0023  0024  0025* 0026  0027  0028  0029  002a*\n"
                + "    MSC (0004): 0004 \n"
                + "    LED (0011): 0000* 0001  0002 \n"
                + "  input props:\n"
                + "    <none>\n";
        assertEquals(keys(0x1d, 0x25, 0x2a), KeySnapshot.parse(text), "LED 의 별표는 세지 않는다");
    }

    @Test void 눌린_키가_없으면_비어_있다() {
        String text = "add device 1: /dev/input/event8\n  name:     \"Lab Mouse\"\n  events:\n"
                + "    KEY (0001): 0110  0111  0112 \n    REL (0002): 0000  0001  0008 \n  input props:\n    <none>\n";
        assertTrue(KeySnapshot.parse(text).isEmpty());
        assertTrue(KeySnapshot.parse("add device 1: /dev/input/event3\n  events:\n    SW  (0005): 0000*\n").isEmpty(), "KEY 줄이 없는 장치");
    }

    @Test void 마우스_버튼도_읽는다() {
        assertEquals(keys(0x110), KeySnapshot.parse("  events:\n    KEY (0001): 0110* 0111  0112 \n"));
    }

    @Test void 모르는_모양이면_모른다고_한다() {
        assertNull(KeySnapshot.parse(""));
        assertNull(KeySnapshot.parse("could not open /dev/input/event7, Permission denied\n"));
        assertNull(KeySnapshot.parse("  events:\n    KEY (0001): 00zz* 0002 \n"));
    }
}
