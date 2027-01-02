package io.github.gjaku1031.pocketop;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import io.github.gjaku1031.pocketop.notify.AndroidPhoneNotify;
import io.github.gjaku1031.pocketop.session.PocketopOff;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 명령이 달린 {@code pocketop notify} 의 폰 알림을 눌렀다 ({@link AndroidPhoneNotify}). 화면은 띄우지 않는다.
 * 매니페스트에 exported=false 로 둔다: Pocketop 의 알림만 보낸다.
 */
public final class NotifyTapReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        // 종료 타일로 꺼 둔 Pocketop: 남은 알림을 눌렀다고 우분투를 켜지 않는다 (Pocketop 화면이 열리면 풀린다)
        if (PocketopOff.isOff(c)) AndroidPhoneNotify.say(c, Texts.get(R.string.notify_tap_off));
        else AndroidPhoneNotify.tapped(c, i);
    }
}
