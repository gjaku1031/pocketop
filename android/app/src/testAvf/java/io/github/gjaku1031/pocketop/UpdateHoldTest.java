package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.monitorapp.MoonlightApp;
import io.github.gjaku1031.pocketop.vm.VmPort;

import org.junit.jupiter.api.Test;

import java.io.Closeable;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** 업데이트를 설치하는 동안 모니터에 보이는 까닭과, 가상 머신을 놓는 때 */
class UpdateHoldTest {
    private final MonitorApps apps = new MonitorApps(new MoonlightApp(() -> null, () -> null));
    private final List<String> vm = new ArrayList<>();
    private boolean broken;
    private MonitorApps made = apps;
    private final UpdateHold hold = new UpdateHold((VmPort) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {VmPort.class}, (p, m, args) -> {
        if (!m.getName().equals("hold")) throw new AssertionError(m);
        if (broken) throw new IOException("답하지 않음");
        vm.add("붙잡음");
        return (Closeable) () -> vm.add("놓음, 모니터 " + (apps.hold() == null ? "풀림" : "아직"));
    }), () -> made, Runnable::run);

    @Test void 붙잡는_동안_까닭을_보이고_놓으면_데스크탑이_돌아온다() {
        hold.on();
        assertEquals(R.string.notice_updating, apps.hold());
        apps.open(MonitorApp.DESKTOP);
        assertEquals(R.string.notice_updating, apps.hold(), "타일을 눌러도 그대로");
        hold.off();
        assertNull(apps.hold());
        assertEquals(List.of("붙잡음", "놓음, 모니터 아직"), vm, "데스크탑이 돌아오기 전에 켤 수 있어야 한다");
    }

    @Test void 놓으면_사람이_누르지_않아도_모니터가_데스크탑으로_돌아온다() {
        apps.attach(new MonitorApps.Screen() {
            @Override public void beforeSwitch() { }
            @Override public void applyFront() { vm.add("모니터에 " + (apps.guiSurface() ? "데스크탑의 창" : "안내")); }
            @Override public void afterSwitch() { }
        }, null);
        hold.on();
        hold.off();
        // 새 창을 받은 :gpu 가 꺼진 가상 머신을 켠다 (ScreenOwner.surface)
        assertEquals(List.of("모니터에 안내", "붙잡음", "놓음, 모니터 아직", "모니터에 데스크탑의 창"), vm);
    }

    @Test void 꺼_둔_데스크탑을_타일로_켜면_그때_까닭을_보인다() {
        apps.quitDesktop();
        Integer quit = apps.hold();
        hold.on();
        assertEquals(quit, apps.hold(), "꺼 둔 것은 그대로");
        apps.open(MonitorApp.DESKTOP);
        assertEquals(R.string.notice_updating, apps.hold());
        apps.quitDesktop();
        hold.off();
        assertEquals(quit, apps.hold(), "다시 껐으면 놓아도 켜지지 않는다");
        apps.open(MonitorApp.DESKTOP);
        assertNull(apps.hold(), "놓은 뒤에는 걸지 않는다");
    }

    @Test void 가상_머신이나_화면이_없어도_놓을_수_있다() {
        broken = true;
        hold.on();
        assertEquals(R.string.notice_updating, apps.hold());
        hold.off();
        assertNull(apps.hold());
        made = null;
        broken = false;
        hold.on();
        hold.off();
        hold.off();   // 붙잡지 않았어도 불린다
        assertEquals(List.of("붙잡음", "놓음, 모니터 풀림"), vm);
    }
}
