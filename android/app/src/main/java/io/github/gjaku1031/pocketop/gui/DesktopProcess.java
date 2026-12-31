package io.github.gjaku1031.pocketop.gui;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

/** 데스크탑 서비스({@link GuiService})가 도는 프로세스 */
public final class DesktopProcess {
    private DesktopProcess() { }

    /**
     * 프로세스의 이름. 판마다 다르므로(지금 판 {@code :wayland}, avf 판 {@code :gpu}) 매니페스트에 적힌 것을 읽는다.
     *
     * @param c 아무 Context
     * @return 꾸러미 이름까지 붙은 프로세스 이름
     */
    public static String name(Context c) {
        try {
            return c.getPackageManager().getServiceInfo(new ComponentName(c, GuiService.class), 0).processName;
        } catch (PackageManager.NameNotFoundException e) {
            throw new IllegalStateException(e);   // 제 매니페스트에 있는 서비스다
        }
    }
}
