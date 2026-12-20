package io.github.gjaku1031.pocketop.screen.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Map;

/**
 * '나중에(종료 때)' 로 미룬 우분투 일 하나 (결정 71): 데스크탑이 닫히는 갱신과 복원. 종료 타일을 누르면 이 일부터 하고, 끝나면 끈다.
 * 안 됐거나 허용하지 않았으면 끄지 않고 까닭을 보인다. 다시 누르면 그냥 꺼진다. 그 사이 앱이 다시 떠도 남게 디스크에 둔다. 메인 스레드.
 * 화면 층이다: 미룬 일을 설정 화면과 같은 명령의 길({@code PocketopCommands.screen})로 돌리고 머리줄·우분투 정보를 고친다
 */
public final class QuitLater {
    private static final long POLL_MS = 300;
    @android.annotation.SuppressLint("StaticFieldLeak")   // 앱 Context 만 쥔다
    private static QuitLater instance;

    /**
     * 프로세스에 하나인 것을 얻는다.
     *
     * @param c 아무 Context (앱 Context 만 쥔다)
     * @return 하나인 것
     */
    public static synchronized QuitLater of(Context c) {
        if (instance == null) instance = new QuitLater(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 종료하려고 이 일을 하는 중이다 */
    private volatile boolean quitting;
    /** 복원이 끝났다: 다시 띄우는 대신 끈다 */
    private volatile boolean restored;

    private QuitLater(Context app) { this.app = app; }

    private SharedPreferences prefs() { return app.getSharedPreferences("pocketop-later", Context.MODE_PRIVATE); }

    /**
     * 미룬 명령. 없으면 null
     *
     * @return 명령 이름, 또는 null
     */
    public String command() { return prefs().getString("command", null); }

    /**
     * 종료할 때 할 명령을 적는다 (앞의 것은 바꾼다).
     *
     * @param command 명령 이름
     * @param picked 복원할 파일 ({@code Call.picked}), 없으면 null
     */
    public void set(String command, String picked) {
        prefs().edit().clear().putString("command", command).putString("picked", picked).apply();
        UbuntuInfo.of(app).changed();
    }

    /** 미룬 명령을 지운다. */
    public void clear() {
        prefs().edit().clear().apply();
        UbuntuInfo.of(app).changed();
    }

    /**
     * 종료 타일을 눌렀다. 미룬 일이 있으면 그것부터 하고 true
     *
     * @param act 폰 화면의 Activity (머리줄 알림)
     * @return 미룬 일을 시작했거나 하는 중이면 참
     */
    public boolean run(PocketopActivity act) {
        if (quitting) return true;
        String command = command(), picked = prefs().getString("picked", null);
        if (command == null) return false;
        clear();
        quitting = true;
        restored = false;
        act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.later_first));
        Map<String, String> args = command.equals(SettingsUbuntu.REFRESH) ? SettingsUbuntu.refresh(true) : Map.of();
        PocketopCommands.get(app).screen.run(command, () -> args, picked, reply -> main.post(() -> {
            if (reply.error) {
                quitting = false;
                PocketopCommands.get(app).tell(PhoneHeadline.Toast.WARN, reply.text.split("\n")[0]);
            } else whenIdle(command.equals(SettingsUbuntu.REFRESH));
        }));
        return true;
    }

    /**
     * 복원이 끝나 앱을 다시 띄울 차례다. 종료하는 중이었으면 다시 띄우지 않게 true
     *
     * @return 끄면 참
     */
    public boolean instead() {
        restored = quitting;
        return restored;
    }

    private void whenIdle(boolean done) {
        if (GuestWork.PROCESS.now() != null || PocketopCommands.get(app).runningJob() != null) {
            main.postDelayed(() -> whenIdle(done), POLL_MS);
            return;
        }
        quitting = false;
        if (done || restored) PocketopCommands.get(app).quitPocketop();   // 안 됐으면 백업 쪽이 까닭을 이미 알렸다
    }
}
