package io.github.gjaku1031.pocketop.capability;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.DeckRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.text.Texts;

/** DeX 가 모니터를 가져갔는지 지켜본다 ({@link DexTakeover} 의 안드로이드 쪽). 메인 스레드에서만 */
public final class DexWatch {
    /** 마지막 소식 뒤 이만큼 조용하면 본다: 꽂은 직후 화면이 빠졌다 붙는 사이(10초에 세 번)보다 길다 */
    private static final long SETTLE_MS = 4_000;
    private static final String KEY = "dex-takeover";

    private static boolean started;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DexTakeover takeover;
    private final Runnable look = this::look;

    /** 이 폰에 삼성 DeX 가 있다 */
    public static boolean present(Context c) { return SamsungDex.present(c); }

    /** DeX 가 지금 켜져 있다 */
    public static boolean on(Context c) { return SamsungDex.on(c); }

    /**
     * DeX 설정 화면을 여는 공개된 길이 없어 설정의 첫 화면을 연다. 어디로 들어가는지는 부르는 쪽의 글이 말한다.
     * 남아 있던 설정 창은 비운다: 안 비우면 첫 화면이 아니라 그 창의 마지막 화면이 나온다
     */
    public static Intent settings() {
        return new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    /** {@code DeckService} 가 시작할 때 (여러 번 불러도 한 번). DeX 가 없는 폰에서는 아무것도 듣지 않는다 */
    public static void start(Context c) {
        if (started || !SamsungDex.present(c)) return;
        started = true;
        new DexWatch(c.getApplicationContext());
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")   // 깃발은 안드로이드 13 부터 있다
    private DexWatch(Context app) {
        this.app = app;
        Notices notices = AndroidNotices.of(app).notices;
        takeover = new DexTakeover(new DexTakeover.Notice() {
            @Override public void post() {
                notices.post(DeckRequest.act(KEY, Texts.get(R.string.notice_dex_title), Texts.get(R.string.notice_dex_text),
                        Texts.get(R.string.notice_button_settings)), a -> { if (a.outcome() == Outcome.ALLOWED) main.post(DexWatch.this::openSettings); });
            }
            @Override public void withdraw() { notices.withdraw(KEY); }
        });
        // 삼성이 알리는 DeX 켜짐·꺼짐. 남이 흉내 내도 상태를 다시 읽을 뿐이라 바깥에 열어 둔다
        IntentFilter f = new IntentFilter("android.app.action.ENTER_KNOX_DESKTOP_MODE");
        f.addAction("android.app.action.EXIT_KNOX_DESKTOP_MODE");
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { soon(); }
        };
        if (Api.android13()) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else app.registerReceiver(r, f);
        // 화면이 붙고 떨어지는 때도 본다. 어느 것이 모니터인지는 여기서 정하지 않고 MonitorFeed 에 묻는다
        app.getSystemService(DisplayManager.class).registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { soon(); }
            @Override public void onDisplayRemoved(int id) { soon(); }
            @Override public void onDisplayChanged(int id) { }
        }, main);
        soon();
    }

    private void soon() {
        main.removeCallbacks(look);
        main.postDelayed(look, SETTLE_MS);
    }

    private void look() {
        boolean dex = SamsungDex.on(app), monitor = MonitorFeed.of(app).monitor().connected();
        Log.i(Capabilities.TAG, "DeX " + (dex ? "켜짐" : "꺼짐") + ", 앱이 쓰는 모니터 " + (monitor ? "있음" : "없음"));
        takeover.settled(dex, monitor);
    }

    private void openSettings() { app.startActivity(settings()); }
}
