package io.github.gjaku1031.pocketop.mcp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Claude 의 확인 요청 알림({@link PhonePrompts})의 답: '허용'·'거절'·답장 칸, 그리고 업데이트 설치 확인 알림의 누름.
 * 매니페스트에 exported=false — Deck 의 알림만 보낸다.
 */
public final class McpReceiver extends BroadcastReceiver {
    /** '눌러서 설치 확인' 알림의 누름: 기다리는 업데이트 설치의 시스템 확인 창을 다시 띄운다 */
    public static final String ACTION_INSTALL = "io.github.gjaku1031.pocketop.mcp.INSTALL_CONFIRM";

    @Override public void onReceive(Context c, Intent i) {
        // 종료 타일로 꺼 둔 Deck (#496): 지우기 전에 남은 알림의 단추로 다시 일을 시작하지 않는다 (Deck 화면이 열리면 풀린다)
        if (io.github.gjaku1031.pocketop.DeckOff.isOff(c)) { android.util.Log.i(Commands.TAG, "알림 단추 무시: 종료 타일로 꺼 둠"); return; }
        // targetSdk 28 이라 알림의 누름을 받은 수신기가 화면을 띄울 수 있다 (알림 트램펄린 제한은 31 부터)
        if (ACTION_INSTALL.equals(i.getAction())) { io.github.gjaku1031.pocketop.update.Updater.get(c).reopenInstall(c); return; }
        PhonePrompts.get(c).onAnswer(i);
    }
}
