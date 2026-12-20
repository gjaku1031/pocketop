package io.github.gjaku1031.pocketop.screen.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbManager;
import android.os.BatteryManager;

import java.util.function.Consumer;

/**
 * USB-C 에 무언가 꽂힌 것이 보이는지 (#143). 앱 권한만으로 읽는다: 포트의 자세한 상태({@code UsbPortStatus})는 시스템 권한이 있어야 한다.
 * 하나로는 모자라 셋을 본다. 충전하지 않는 어댑터는 배터리에, 장치가 아닌 화면은 장치 목록에 나오지 않는다.
 */
final class UsbPlug {
    private UsbPlug() { }

    /** {@code UsbManager.ACTION_USB_STATE} 와 그 값들. 감춰진 상수이지만 누구에게나 오는, 마지막 것이 남는 방송이다 */
    private static final String USB_STATE = "android.hardware.usb.action.USB_STATE", CONNECTED = "connected", HOST_CONNECTED = "host_connected";

    /**
     * @param power  배터리 방송의 {@link BatteryManager#EXTRA_PLUGGED}. 무선 충전은 꽂은 것이 아니다
     * @param port   폰이 USB 로 컴퓨터나 장치와 이어졌다
     * @param device USB 장치가 잡혔다
     */
    static boolean seen(int power, boolean port, boolean device) {
        return (power & (BatteryManager.BATTERY_PLUGGED_AC | BatteryManager.BATTERY_PLUGGED_USB)) != 0 || port || device;
    }

    /** 지금 값부터, 시스템이 알릴 때마다 메인 스레드에서 out (그대로여도 부른다). 돌려주는 것을 부르면 그만 듣는다 */
    static Runnable watch(Context c, Consumer<Boolean> out) {
        Context app = c.getApplicationContext();
        UsbManager usb = app.getSystemService(UsbManager.class);
        BroadcastReceiver r = new BroadcastReceiver() {
            private int power;
            private boolean port;

            @Override public void onReceive(Context context, Intent i) {
                if (Intent.ACTION_BATTERY_CHANGED.equals(i.getAction())) power = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                else if (USB_STATE.equals(i.getAction())) port = i.getBooleanExtra(CONNECTED, false) || i.getBooleanExtra(HOST_CONNECTED, false);
                out.accept(seen(power, port, usb != null && !usb.getDeviceList().isEmpty()));
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);   // 이것과 USB_STATE 는 마지막 방송이 남아 있어 바로 온다
        f.addAction(USB_STATE);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        app.registerReceiver(r, f);
        return () -> app.unregisterReceiver(r);
    }
}
