package io.github.gjaku1031.pocketop;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.net.AndroidPorts;

import java.util.Map;

/**
 * 바깥에 연 SSH 의 알림에서 온 것 ({@link AndroidPorts}). '닫기' 는 명령 {@code port close} 를 화면 입구로 부른다. 밀어 지운 알림은 다시 띄운다:
 * 지웠다고 닫으면 밖에서 쓰던 길이 실수로 끊기고, 그대로 두면 열린 문이 보이지 않는다. 알림을 아예 끄면 문을 닫아 둔다.
 * 위험해져 닫은 문의 '다시 열기' 는 명령 {@code port open} 이라 허용 창이 다시 뜬다.
 */
public final class PortNoticeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (AndroidPorts.ACTION_CLOSE.equals(i.getAction()))
            PocketopCommands.get(c).screen.run("port_close", Map::of, reply -> Log.i(AndroidPorts.TAG, "알림의 닫기: " + reply.text));
        else if (AndroidPorts.ACTION_ALLOW.equals(i.getAction())) {
            Map<String, String> args = Map.of("port", Integer.toString(i.getIntExtra(AndroidPorts.GUEST, 0)), "phone", Integer.toString(i.getIntExtra(AndroidPorts.PHONE, 0)));
            PocketopCommands.get(c).screen.run("port_open", () -> args, reply -> Log.i(AndroidPorts.TAG, "알림의 다시 열기: " + reply.text));
        } else AndroidPorts.showAgain();   // 밀어 지웠거나, 사람이 알림을 끄거나 켰다: 보일 수 없으면 문을 닫고 보일 수 있으면 다시 연다
    }
}
