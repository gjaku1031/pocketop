package io.github.gjaku1031.pocketop.gui;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import java.io.FileDescriptor;
import java.io.PrintWriter;

/**
 * avf 판의 데스크탑 서비스 ({@code :gpu}): 가상 머신이 그린 화면을 모니터에 내고 입력을 넘긴다. 일은 {@link VmDesktop} 이 한다.
 * 이 프로세스가 죽어도 가상 머신({@code :vm})은 산다: 안드로이드가 다시 띄우면 메인이 창을 다시 주고, 화면을 다시 잇는다
 */
public class GuiService extends Service {
    /**
     * 프로세스에 하나. 메인 프로세스가 죽으면 안드로이드가 이 서비스를 없애고, 다시 뜬 메인이 묶으면 같은 프로세스에 새 인스턴스를 만든다.
     * 그동안에도 화면은 이어져 있으므로 새 인스턴스는 돌던 것을 내준다 (F-62). 메인 스레드
     */
    private static VmDesktop desktop;

    @Override public IBinder onBind(Intent intent) {
        if (desktop == null) desktop = new VmDesktop(this);
        return desktop;
    }

    /** 묶은 쪽이 없어졌다. 메인이 죽었으면 창도 죽었는데 거두라는 말이 오지 않는다 */
    @Override public void onDestroy() {
        if (desktop != null) desktop.clear();
        super.onDestroy();
    }

    @Override protected void dump(FileDescriptor fd, PrintWriter out, String[] args) {
        if (desktop != null) out.println(desktop.describe());
    }
}
