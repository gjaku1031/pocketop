package io.github.gjaku1031.pocketop;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.remote.AndroidRemote;

import java.util.Map;

/**
 * 원격 통로 알림의 '닫기' (docs/REMOTE.md). 폰에서 사람이 누른 것이라 명령 {@code remote close} 를 화면 입구로 부른다 (ADR-0072: 바꾸는 길은 명령을 지난다).
 * 매니페스트에 exported=false 로 둔다: Pocketop 의 알림만 보낸다.
 */
public final class RemoteCloseReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (!AndroidRemote.ACTION_CLOSE.equals(i.getAction())) return;
        PocketopCommands.get(c).screen.run("remote_close", Map::of, reply -> Log.i(AndroidRemote.TAG, "알림의 닫기 → " + reply.text));
    }
}
