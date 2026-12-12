package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import android.os.IBinder;
import org.junit.jupiter.api.Test;

class GuiServiceTest {
    @Test void 서비스가_새로_만들어져도_컴포지터와_데스크탑을_쥔_것은_하나다() {
        GuiService first = new GuiService();
        IBinder b = first.onBind(null);
        assertNotNull(b);
        first.onDestroy();   // 메인 프로세스가 죽었다
        GuiService second = new GuiService();
        assertSame(b, second.onBind(null));
        second.onDestroy();
        assertSame(b, new GuiService().onBind(null));
    }
}
