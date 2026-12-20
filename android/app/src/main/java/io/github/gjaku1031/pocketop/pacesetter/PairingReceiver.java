package io.github.gjaku1031.pocketop.pacesetter;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * 페어링 알림의 '코드 입력' 답장 (#242). 설정의 페어링 창은 다른 앱으로 가면 닫혀서, 알림을 내려 그 위에서 코드를 받는다.
 * Pocketop 알림에서 답장 칸을 쓰는 것은 이 코드뿐이다 (ADR-0034).
 * 매니페스트에 exported=false 로 둔다: Pocketop 의 알림만 보낸다.
 */
public final class PairingReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        // 종료 타일로 꺼 둔 Pocketop (#496): 지우기 전에 남은 알림의 단추로 페어링을 시작하지 않는다 (Pocketop 화면이 열리면 풀린다)
        if (io.github.gjaku1031.pocketop.session.PocketopOff.isOff(c)) { android.util.Log.i(MonitorPacesetter.TAG, "알림 단추 무시: 종료 타일로 꺼 둠"); return; }
        Bundle r = RemoteInput.getResultsFromIntent(i);
        CharSequence text = r == null ? null : r.getCharSequence(MonitorPacesetter.KEY_CODE);
        MonitorPacesetter.of(c).onPairingInput(text == null ? "" : text.toString().strip());
    }
}
