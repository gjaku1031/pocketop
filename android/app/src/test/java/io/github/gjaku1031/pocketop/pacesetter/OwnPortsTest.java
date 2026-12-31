package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 우분투의 포트와 폰의 adbd 를 가르는 규칙 */
class OwnPortsTest {
    private long now = 1000;
    private final OwnPorts ports = new OwnPorts(() -> now);

    @Test void 연_번호와_막_닫은_번호는_adbd_가_아니다() {
        assertTrue(ports.open(40000));
        assertFalse(ports.adbd(40000));
        ports.close(40000);
        now += OwnPorts.AFTER_MS;
        assertFalse(ports.adbd(40000), "닫기 직전에 들은 답일 수 있다");
        now++;
        assertTrue(ports.adbd(40000));
    }

    @Test void adbd_라고_믿은_번호는_우분투에_열지_않는다() {
        assertTrue(ports.adbd(40000));
        assertFalse(ports.open(40000));
        ports.close(40000);   // 열지 못한 문도 닫는다
        assertTrue(ports.adbd(40000), "열지 않은 것은 닫아도 아무 일 없다");
        assertTrue(ports.open(40001));
    }
}
