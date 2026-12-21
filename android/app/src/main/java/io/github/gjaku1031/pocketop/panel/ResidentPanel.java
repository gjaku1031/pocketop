package io.github.gjaku1031.pocketop.panel;

import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 일꾼 상주 안에서 {@link PanelDesk} 가 폰에 닿는 길: 지킴이 프로세스 띄우기, 대신 켜기, 상태 파일 */
@NotShown("셸 프로세스의 로그")
public final class ResidentPanel implements PanelDesk.Port {
    private final PanelHands hands;
    private final int uid;

    private ResidentPanel(PanelHands hands, int uid) {
        this.hands = hands;
        this.uid = uid;
    }

    /**
     * 상주가 뜰 때 한 번 만든다. 앞에서 꺼진 채 남은 패널이 있으면 뒷 스레드에서 켠다.
     *
     * @param apk 지금 APK 경로
     * @param pkg 앱의 패키지 이름
     * @param uid 앱 uid
     * @return 끄고 켜는 자리
     */
    public static PanelDesk open(String apk, String pkg, int uid) {
        PanelDesk d = new PanelDesk(new ResidentPanel(new PanelHands(apk, pkg), uid));
        d.recover();
        return d;
    }

    @Override public PanelDesk.Guard start() {
        Process p;
        try {
            p = hands.guard(uid).start();
        } catch (IOException e) {
            Log.w(PanelHands.TAG, "지킴이를 띄우지 못함", e);
            return null;
        }
        BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        return new PanelDesk.Guard() {
            @Override public String next() {
                try { return out.readLine(); } catch (IOException e) { return null; }
            }
            @Override public void ask() {
                try {
                    p.getOutputStream().write('\n');
                    p.getOutputStream().flush();
                } catch (IOException e) {
                    Log.i(PanelHands.TAG, "지킴이가 이미 끝남");
                }
            }
            @Override public void kill() { p.destroyForcibly(); }
        };
    }

    @Override public boolean light() {
        try {
            if (!hands.awake()) {
                sleep(PanelGuard.SLEEP_SETTLE_MS);   // 잠들다 만 것이면 안드로이드가 다시 켜지 않는다
                if (!hands.awake()) return true;   // 깨어날 때 안드로이드가 켠다
            }
        } catch (RuntimeException e) {
            Log.w(PanelHands.TAG, "깨어 있는지 모름", e);
        }
        hands.power(true);
        return hands.mode() == PanelDump.Mode.ON;
    }

    @Override public String recorded() {
        try {
            return new String(Files.readAllBytes(new File(PanelState.FILE).toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    @Override public void recordOn(String why) { PanelHands.note(new PanelState(PanelState.What.ON, why, PanelHands.now())); }

    @Override public boolean guardRuns() { return PanelGuardMain.running(); }

    @Override public void later(Runnable job) {
        Thread t = new Thread(job, "pocketop-panel");
        t.setDaemon(true);
        t.start();
    }

    @Override public void sleep(long ms) { SystemClock.sleep(ms); }
}
