package io.github.gjaku1031.pocketop.gui;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;

/** 데스크탑 서비스({@link GuiService})가 도는 프로세스 */
public final class DesktopProcess {
    private DesktopProcess() { }

    /**
     * 프로세스의 이름. 판마다 다르므로(지금 판 {@code :wayland}, avf 판 {@code :gpu}) 매니페스트에 적힌 것을 읽는다.
     *
     * @param c 아무 Context
     * @return 꾸러미 이름까지 붙은 프로세스 이름. 읽지 못하면 어느 프로세스와도 같지 않은 빈 글
     */
    public static String name(Context c) {
        try {
            return c.getPackageManager().getServiceInfo(new ComponentName(c, GuiService.class), 0).processName;
        } catch (PackageManager.NameNotFoundException e) {
            // 제 매니페스트에 있는 서비스라 날 일이 없다. 그래도 서비스가 뜰 때 불리므로 이것 때문에 메인이 죽지는 않게 한다
            Log.e(DesktopCodes.TAG, "데스크탑 서비스의 프로세스 이름을 읽지 못함", e);
            return "";
        }
    }
}
