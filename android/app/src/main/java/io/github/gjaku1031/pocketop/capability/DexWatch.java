package io.github.gjaku1031.pocketop.capability;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Readings.Found;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.text.Texts;

/** DeX 가 모니터를 가져갔는지 지켜본다 ({@link DexTakeover} 의 안드로이드 쪽). 메인 스레드에서만 */
public final class DexWatch {
    /** 마지막 소식 뒤 이만큼 조용하면 본다: 꽂은 직후 화면이 빠졌다 붙는 사이(10초에 세 번)보다 길다 */
    private static final long SETTLE_MS = 4_000;
    private static final long SHELL_MS = 8_000;
    private static final String KEY = "dex-takeover";

    private static boolean started;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DexTakeover takeover;
    private final Runnable look = this::look;
    /** 새 DeX 다: 서비스도 삼성의 방송도 없다 */
    private final boolean renewed;
    /** 몇 번째로 보는지: 셸에 묻는 사이에 또 바뀌었으면 앞의 답은 버린다 */
    private int turn;

    /**
     * 이 폰에 삼성 DeX 가 있는지.
     *
     * @param c 아무 Context
     * @return 있으면 true
     */
    public static boolean present(Context c) { return SamsungDex.present(c); }

    /**
     * DeX 가 지금 켜져 있는지.
     *
     * @param c 아무 Context
     * @return 켜진 것을 확인했으면 true. 모르면 false
     */
    public static boolean on(Context c) { return SamsungDex.on(c) == Found.YES; }

    /**
     * 새 DeX 인지: 설정에 '자동 시작' 이 없고, 모니터에 무엇을 보일지(확장·미러링)를 고른다.
     *
     * @param c 아무 Context
     * @return 새 DeX 면 true (안내 글이 달라진다)
     */
    public static boolean renewed(Context c) { return SamsungDex.renewed(c); }

    /**
     * DeX 설정 화면을 여는 공개된 길이 없어 설정의 첫 화면을 연다. 어디로 들어가는지는 부르는 쪽의 글이 말한다.
     * 남아 있던 설정 창은 비운다: 안 비우면 첫 화면이 아니라 그 창의 마지막 화면이 나온다
     *
     * @return 새 task 로 여는 설정 Intent
     */
    public static Intent settings() {
        return new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    /**
     * 지켜보기를 시작한다. {@code PocketopService} 가 시작할 때 (메인 스레드, 여러 번 불러도 한 번). DeX 가 없는 폰에서는 아무것도 듣지 않는다.
     *
     * @param c 아무 Context. 그 앱 Context 로 듣는다
     */
    public static void start(Context c) {
        if (started || !SamsungDex.present(c)) return;
        started = true;
        new DexWatch(c.getApplicationContext());
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")   // 깃발은 안드로이드 13 부터 있다
    private DexWatch(Context app) {
        this.app = app;
        renewed = SamsungDex.renewed(app);
        Log.i(Capabilities.TAG, "DeX 가 있는 폰: " + (renewed ? "새 DeX" : "옛 DeX") + ", 종류 " + SamsungDex.modes() + ", 앱이 읽은 상태 " + SamsungDex.on(app));
        Notices notices = AndroidNotices.of(app).notices;
        takeover = new DexTakeover(new DexTakeover.Notice() {
            @Override public void post() {
                notices.post(PocketopRequest.act(KEY, Texts.get(R.string.notice_dex_title), Texts.get(renewed ? R.string.notice_dex_text_renewed : R.string.notice_dex_text),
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
        // 새 DeX 는 꽂아 둔 채 설정에서 확장과 미러링을 바꿀 수 있다. 값을 읽지 못하는 앱도 바뀐 때는 듣는다
        if (renewed) app.getContentResolver().registerContentObserver(Settings.System.getUriFor(DexSigns.SETTING), false, new ContentObserver(main) {
            @Override public void onChange(boolean self) { soon(); }
        });
        soon();
    }

    private void soon() {
        main.removeCallbacks(look);
        main.postDelayed(look, SETTLE_MS);
    }

    private void look() {
        int now = ++turn;
        boolean monitor = MonitorFeed.of(app).monitor().connected();
        // 새 DeX 의 설정값이 뺀 뒤에 바로 0 이 되는지 모른다: 모니터가 정말 꽂혀 있을 때만 가져간 것으로 본다
        boolean unplugged = renewed && app.getSystemService(DisplayManager.class).getDisplays().length < 2;
        Found dex = unplugged ? Found.NO : SamsungDex.on(app);
        if (!renewed || dex != Found.UNKNOWN || monitor) { settled(dex, monitor); return; }
        new Thread(() -> {
            // 일꾼 상주가 살아 있으면 그에게: 무선 디버깅에 붙지 않는다
            PhoneCommand.Result r = io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).orShell(
                    io.github.gjaku1031.pocketop.shellworker.WorkerVerb.DEX, DexSigns.COMMAND, SHELL_MS);
            Found shell = r.ran() ? DexSigns.on(r.out()) : Found.UNKNOWN;
            if (shell == Found.UNKNOWN) { Log.i(Capabilities.TAG, "DeX 모름: 앱이 읽지 못하고 셸의 답도 없음 (" + (r.ran() ? r.out().trim() : r.why()) + ")"); return; }   // 앞의 알림은 그대로 둔다
            main.post(() -> { if (now == turn) settled(shell, false); });
        }, "pocketop-dex").start();
    }

    private void settled(Found dex, boolean monitor) {
        Log.i(Capabilities.TAG, "DeX " + (dex == Found.YES ? "켜짐" : dex == Found.NO ? "꺼짐" : "모름") + ", 앱이 쓰는 모니터 " + (monitor ? "있음" : "없음"));
        takeover.settled(dex == Found.YES, monitor);   // 알림은 확실할 때만
    }

    private void openSettings() { app.startActivity(settings()); }
}
