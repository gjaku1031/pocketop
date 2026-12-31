package io.github.gjaku1031.pocketop.clip;

import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.util.Log;

import io.github.gjaku1031.pocketop.connectrace.ClipDoor;
import io.github.gjaku1031.pocketop.connectrace.ConnectRace;
import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 폰 클립보드(ClipboardManager)를 가운데 두고 Ubuntu 데스크탑·문라이트 PC 와 텍스트 클립보드를 잇는다. 글이 아닌 것은 판마다의 {@link ClipImages} 가 맡는다.
 * 무엇을 어디로 보낼지는 {@link ClipRelay} 가 정하고, 여기는 안드로이드·컴포지터·스트림에 나르기만 한다.
 * <ul>
 * <li>폰 → 데스크탑: {@link GuiClient#clipboard} (컴포지터 wl_clipboard.c 가 게스트에 내놓는다).</li>
 * <li>데스크탑 → 폰: {@link GuiClient#onGuestClipboard} → setPrimaryClip.</li>
 * <li>폰 → 문라이트 PC: 스트림 중에 {@link MoonlightStream#sendClipboard}, 스트림이 붙을 때도 한 번.</li>
 * <li>문라이트 PC → 폰: PC 는 바뀜을 알려 주지 않아 가져온다 ({@link MoonlightStream#pullClipboard}). 주기적으로 묻지 않고
 *     문라이트를 떠날 때(모니터 앱 바뀜·사용자가 끊음, MoonlightStream 이 끊기 전에)와 스트림 중 Pocketop 이 포커스를 다시 얻을 때.</li>
 * <li>폰 터미널 → 폰: 셸 프로그램의 복사(OSC 52, PocketopActivity.copy → {@link #copy}). 그 바뀜도 여기 알림으로 와서 퍼진다.</li>
 * </ul>
 * 폰 클립보드에 넣는 길은 {@link #put} 하나다: 셸 uid 의 상주에게 넘겨({@link ShellClip}) 셸 이름으로 넣는다 — 앱 이름으로
 * 넣으면 삼성 SystemUI 가 넣을 때마다 '복사했어요' 팝업을 띄운다. 상주가 없거나 실패하면 앱 이름으로 넣고(팝업이 뜬다) 로그 한 줄.
 * 넣기는 뒷 스레드라 늦게 끝난다: 그사이 오는 바뀜 알림의 옛 글은 {@link ClipRelay} 가 거른다.
 * 안드로이드 10 부터 클립보드는 포커스를 가진 앱만 읽는다: Pocketop 이 뒤에 있는 동안 다른 앱에서 복사한 것은 바뀜 알림이 오지 않는다.
 * 그래서 Pocketop 이 포커스를 다시 얻을 때({@link #focused}) 한 번 읽어 퍼뜨린다. '다른 앱을 열어도 모니터로' 를 켜 두면 포커스가 돌아오지
 * 않은 채 데스크탑에 붙일 수 있으므로, 그동안은 셸의 상주가 대신 듣고 알린다 ({@link #away}, {@link ClipAway}, ADR-0079).
 * 글 내용은 로그에 쓰지 않는다 (길이만). Activity 하나에 하나, 메인 스레드.
 */
public final class ClipboardHub {
    static final String TAG = "PocketopClip";

    private final Context ctx;
    private final ClipboardManager cm;
    private final GuiClient gui;
    private final MoonlightStream stream;
    private final ClipRelay relay;
    private final ClipImages images;
    /** 상주에게 넘기는 길. 상주와 소켓으로 이야기해 뒷 스레드 하나에서 줄 서서 */
    private final ShellClip shellClip;
    private final ExecutorService putter = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-clip-put"));
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 넣은 글의 바뀜 알림을 기다리는 시간 ({@link #put}) */
    private static final long SETTLE_MS = 500;
    private final ClipboardManager.OnPrimaryClipChangedListener changed = this::sync;
    /** 뒤에 있는 동안 상주에게서 듣기 */
    private final ClipAway away;
    /** {@link #stop} 뒤에 늦게 온 포커스 알림이 듣기를 다시 켜지 않게 */
    private boolean stopped;
    private final Runnable streamStarted;
    /** 스트림 PC 에서 가져온 글. 건너뛴 까닭은 로그 한 줄 */
    private final MoonlightStream.PcClipboard fromPc;

    /**
     * 폰 클립보드와 데스크탑·문라이트 PC 를 잇는 쪽을 만든다. 듣기는 {@link #start} 부터다 (메인 스레드).
     *
     * @param ctx    폰 클립보드를 읽고 쓸 Context (Activity: 포커스가 있어야 읽힌다)
     * @param gui    데스크탑 컴포지터와의 통로 (데스크탑 클립보드)
     * @param stream 문라이트 스트림 (PC 클립보드)
     */
    public ClipboardHub(Context ctx, GuiClient gui, MoonlightStream stream) {
        this.ctx = ctx;
        this.cm = ctx.getSystemService(ClipboardManager.class);
        this.gui = gui;
        this.stream = stream;
        ConnectRace race = ConnectRace.of(ctx);
        this.shellClip = new ShellClip(race::clipSide);
        this.relay = new ClipRelay(new ClipRelay.Out() {
            @Override public void send(ClipRelay.Side to, String text, Runnable delivered) {
                if (to == ClipRelay.Side.DESKTOP) { if (gui.clipboard(text)) delivered.run(); }
                else stream.sendClipboard(text, delivered);
            }
            @Override public void toPhone(String text, boolean secret) { put(text, secret, "넣기"); }
            @Override public void log(String line) { Log.i(TAG, line); }
        });
        this.images = new ClipImages(ctx, gui, relay);
        this.away = new ClipAway(events -> new ShellClipWatch(race::clipSide, main::post, events).start(), new ClipAway.Out() {
            @Override public void text(String text) { relay.phoneChanged(text); }
            @Override public boolean expectsText() { return relay.phone() != null && !ctx.getSystemService(KeyguardManager.class).isDeviceLocked(); }
            @Override public void log(String line) { Log.i(TAG, line); }
        }, new ClipAway.Timer() {
            private Runnable set;
            @Override public void set(long delayMs, Runnable r) { cancel(); set = r; main.postDelayed(r, delayMs); }
            @Override public void cancel() { if (set != null) main.removeCallbacks(set); set = null; }
        });
        // 스트림이 붙으면 PC 가 무엇을 갖는지 모른다: 지금 폰 글을 읽어 한 번 보낸다 (못 읽으면 마지막으로 본 글)
        this.streamStarted = () -> relay.sideUp(ClipRelay.Side.PC, read());
        this.fromPc = new MoonlightStream.PcClipboard() {
            @Override public void got(String text) { relay.fromPc(text); }
            @Override public void skipped(String why) { Log.i(TAG, why); }
        };
    }

    /** 듣기 시작 (Activity onCreate) */
    public void start() {
        cm.addPrimaryClipChangedListener(changed);
        gui.onGuestClipboard = relay::fromDesktop;
        images.start();
        stream.setOnStarted(streamStarted);
        stream.setPcClipboard(fromPc);
        sync();
    }

    /** 듣기 끝 (Activity onDestroy) */
    public void stop() {
        stopped = true;
        away.want(false);
        cm.removePrimaryClipChangedListener(changed);
        gui.onGuestClipboard = null;
        images.stop();
        stream.clearOnStarted(streamStarted);
        stream.clearPcClipboard(fromPc);
        putter.shutdown();   // 줄 선 넣기는 끝까지 간다
    }

    /** Pocketop 이 창 포커스를 다시 얻었다: 뒤에 있는 동안 다른 앱이나 스트림 PC 에서 복사했을 수 있다 (PC 는 스트림 중일 때만) */
    public void focused() {
        // 뒤에 있는 동안 폰에서 새로 복사했으면 그 글이 PC 로 가는 중이다: 이번엔 PC 에서 가져오지 않는다 (PC 의 예전 글이 덮지 않게)
        if (sync()) { Log.i(TAG, "포커스: 폰 클립보드가 새 글이라 PC 에서 가져오지 않음"); return; }
        stream.pullClipboard();
    }

    /**
     * Pocketop 이 뒤에 있는데 키보드·마우스는 모니터에 남아 있는가: 그동안 다른 앱에서 복사한 글을 상주에게서 듣는다.
     * 앞으로 오면 듣기를 그친다 (그때부터는 안드로이드가 직접 읽힌다). 같은 말은 거른다
     *
     * @param now 지금 그런가
     */
    public void away(boolean now) { away.want(now && !stopped); }

    /**
     * 뒤에 있는 동안 듣기가 마지막에 어땠나 (설정 줄과 {@code pocketop capture status} 가 까닭을 보인다)
     *
     * @return 마지막 결과. 이 화면에서 아직 해 본 적이 없으면 {@link ClipAway.State#UNTRIED}
     */
    public ClipAway.State awayState() { return away.state(); }

    /**
     * 폰에서 복사한 글(폰 터미널의 OSC 52, 안내의 주소)을 폰 클립보드에 (PocketopActivity.copy). 바뀜 알림으로 데스크탑·PC 에도 간다
     *
     * @param text 넣을 글 (null·빈 글은 무시)
     */
    public void copy(String text) {
        if (text == null || text.isEmpty()) return;
        put(text, false, "폰 화면 → 폰 클립보드");
    }

    /**
     * 디버그 {@code debug clip [put]}: put 이면 시험 글 하나를 같은 길로 넣는다 (데스크탑 복사 없이 팝업이 뜨는지 센다.
     * 바뀜 알림으로 데스크탑·PC 에도 간다). 결과는 태그 PocketopClip 줄. 답 한 줄
     *
     * @param command {@code clip} 뒤의 글 ({@code put} 만 안다)
     * @return 답 한 줄
     */
    @NotShown("디버그 답")
    public String debug(String command) {
        if (!command.trim().equals("put")) return "쓰는 법: clip put (결과는 logcat " + TAG + ")";
        String t = "Pocketop 클립 시험 " + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date());
        put(t, false, "시험 글");
        return "넣는 중: " + t + " (결과는 logcat " + TAG + ")";
    }

    /**
     * 폰 클립보드에 넣는다: 상주에게 넘기고, 안 되면 앱 이름으로. 뒷 스레드에서 하고 끝은 메인 스레드에서
     * {@link ClipRelay#phonePut} 로 알린다. 넣었으면 {@link #SETTLE_MS} 뒤에 알린다: 그 글의 바뀜 알림이 넣기 끝보다 늦게 와도
     * 그동안은 ClipRelay 가 옛 글로 거른다 (데스크탑에서 연달아 복사했을 때 앞 글의 늦은 알림). what 은 로그 머리
     */
    private void put(String text, boolean secret, @NotShown("로그") String what) {
        try {
            putter.execute(() -> {
                String why = shellClip.put(text, secret);
                main.post(() -> {
                    boolean ok = true;
                    if (why == null) Log.i(TAG, what + " " + text.length() + "자: 셸 이름으로 넣음");
                    else {
                        Log.i(TAG, what + " " + text.length() + "자: 셸 길 실패 (" + why + ") → 앱 이름으로 넣음 (팝업이 뜬다)");
                        ok = appPut(text, secret);
                    }
                    done(text, ok);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            // stop 뒤 (Activity 가 끝나는 중): 기다리지 않고 앱 이름으로
            done(text, appPut(text, secret));
        }
    }

    private void done(String text, boolean ok) {
        if (ok) main.postDelayed(() -> relay.phonePut(text, true), SETTLE_MS);
        else relay.phonePut(text, false);
    }

    /** 앱 이름으로 넣는다 (앱의 길, 삼성 팝업이 뜬다). 넣었으면 true */
    private boolean appPut(String text, boolean secret) {
        try {
            ClipData clip = ClipData.newPlainText("pocketop", text);
            if (secret) {
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean(ClipDoor.SENSITIVE, true);
                clip.getDescription().setExtras(extras);
            }
            cm.setPrimaryClip(clip);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "폰 클립보드에 넣지 못함 (" + text.length() + "자): " + e.getClass().getSimpleName());
            return false;
        }
    }

    /** 지금 폰 클립보드를 읽어 퍼뜨린다. 못 읽으면(포커스 없음) 아무 일도 없다. 마지막으로 본 것과 다른 새것이었으면 true */
    private boolean sync() {
        ClipData c = primary();
        ClipImages.Seen seen = c == null ? ClipImages.Seen.KNOWN : images.see(c);
        if (seen != ClipImages.Seen.TEXT) return seen == ClipImages.Seen.FRESH;
        String t = text(c);
        return t != null && relay.phoneChanged(t);
    }

    /** 폰 클립보드의 글. 글이 아니거나 (그림·파일, 판마다 넘기지 않는 것) 못 읽으면 null */
    private String read() {
        ClipData c = primary();
        return c == null || images.see(c) != ClipImages.Seen.TEXT ? null : text(c);
    }

    /** 폰 클립보드에 든 것. 비었거나 못 읽으면 null */
    private ClipData primary() {
        try {
            ClipData c = cm.getPrimaryClip();   // 포커스가 없으면 안드로이드 10+ 은 null 을 준다
            return c == null || c.getItemCount() == 0 ? null : c;
        } catch (RuntimeException e) {
            Log.w(TAG, "폰 클립보드 읽기 실패: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** 그 글. 글이 아니거나(그림·파일) 못 읽으면 null */
    private String text(ClipData c) {
        try {
            ClipDescription d = c.getDescription();
            if (d != null && !d.hasMimeType("text/*")) return null;   // 텍스트만
            CharSequence t = c.getItemAt(0).coerceToText(ctx);
            return t == null ? null : t.toString();
        } catch (RuntimeException e) {
            Log.w(TAG, "폰 클립보드 읽기 실패: " + e.getClass().getSimpleName());
            return null;
        }
    }
}
