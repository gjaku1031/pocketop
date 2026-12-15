package io.github.gjaku1031.pocketop.usage;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.DesktopBarWidget;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.NotShown;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 모니터 상단 바의 Claude 사용량을 게스트에서 받는다 (ADR-0029 결정 3, #332 단순화: 터미널 머신에 기대지 않는다).
 * 게스트에도 Claude Code 가 로그인돼 있어(~/.claude/.credentials.json) 사용량 스크립트를 게스트에서 30초마다 돌린다.
 * 스크립트 원본은 저장소 tools/usage/claude-usage-store.py: 빌드가 assets/linux/pocketop-claude-usage 로 묶고
 * 앱이 켤 때마다 게스트 {@link #SCRIPT} 에 쓴다 ({@code guest.LinuxRuntime}). 받은 값은 메인 스레드에서 넘긴다.
 * 값을 보이는 곳이 없으면 돌리지 않는다 ({@link #show}, 데스크탑에 우리 위 막대가 없을 때도): 스크립트는 api.anthropic.com 에 묻고,
 * 만료된 로그인을 갱신해 사용자의 파일을 고쳐 쓴다 (#144, 이 저장소 #172).
 */
public final class GuestClaudeUsage {
    static final String TAG = "PocketopUsage";
    /** 게스트 안 스크립트 자리 */
    public static final String SCRIPT = "/usr/local/lib/pocketop/claude-usage-store.py";
    private static final long EVERY_MS = 30_000;
    private static final int TIMEOUT_SEC = 20;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Consumer<ClaudeUsage> got;
    private ClaudeUsage last;
    /** 같은 실패를 30초마다 되풀이해 로그에 남기지 않게 */
    private String lastError;

    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-claude-usage");
        t.setDaemon(true);
        return t;
    });

    /** got = 새 값 (메인 스레드). 실패면 이전 값에 실패 표시를 붙여 넘긴다 ({@link ClaudeUsage#failedAfter}) */
    public GuestClaudeUsage(Consumer<ClaudeUsage> got) { this.got = got; }

    /** 값을 보이는 곳이 생김(바로 한 번, 그 뒤 30초마다)·없어짐(멈춘다). 메인 스레드 */
    public void show(boolean on) {
        main.removeCallbacks(tick);
        if (on) tick.run();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            IO.execute(GuestClaudeUsage.this::poll);
            main.postDelayed(this, EVERY_MS);
        }
    };

    @NotShown("까닭은 로그에만")
    private void poll() {
        String out = null, why = null;
        if (LinuxRuntime.context() == null || !LinuxRuntime.available()) why = "우분투 없음";
        else if (!DesktopBarWidget.placed()) return;
        else {
            try { out = run(); }
            catch (IOException | RuntimeException e) {
                Log.w(TAG, "사용량 스크립트를 돌리지 못함", e);
                why = "스크립트를 돌리지 못함";
            }
        }
        long now = SystemClock.elapsedRealtime();
        ClaudeUsage u = null;
        if (out != null) {
            try { u = ClaudeUsage.parse(out.trim(), now, GuestClaudeUsage::decodeJson); }
            catch (Exception ignored) { why = "깨진 출력: " + out.substring(0, Math.min(200, out.length())); }
            if (u == null && why == null) why = "빈 출력";
        }
        ClaudeUsage r = u;
        String w = why;
        main.post(() -> {
            if (r != null) { lastError = null; last = r; }
            else {
                if (!w.equals(lastError)) Log.w(TAG, "사용량 갱신 실패: " + w);
                lastError = w;
                last = ClaudeUsage.failedAfter(last, now);
            }
            got.accept(last);
        });
    }

    /** 게스트 python3 로 스크립트의 json 하위 명령 (HOME 은 게스트 홈: 게스트의 Claude Code 로그인을 쓴다) */
    private static String run() throws IOException {
        Process p = LinuxRuntime.process("/usr/bin/python3", SCRIPT, "json").start();
        p.getOutputStream().close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Thread drainErr = drain(p.getErrorStream());
        try (InputStream in = p.getInputStream()) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0 && out.size() < 1 << 20) out.write(b, 0, n);
        }
        try {
            if (!p.waitFor(TIMEOUT_SEC, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException(TIMEOUT_SEC + "초 안에 끝나지 않음"); }
            drainErr.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("중간에 멈춤");
        }
        return out.toString("UTF-8");
    }

    private static Thread drain(InputStream in) {
        Thread t = new Thread(() -> {
            byte[] b = new byte[4096];
            try { while (in.read(b) > 0) { /* 버린다: 스크립트는 실패를 제 로그 파일에 남긴다 */ } } catch (IOException ignored) { }
        }, "pocketop-claude-usage-err");
        t.setDaemon(true);
        t.start();
        return t;
    }

    /** {@link ClaudeUsage.Decoder}: org.json → Map/List (JSON null 은 Java null) */
    private static Map<String, Object> decodeJson(String json) throws JSONException { return toMap(new JSONObject(json)); }

    private static Map<String, Object> toMap(JSONObject o) {
        Map<String, Object> m = new HashMap<>();
        for (Iterator<String> it = o.keys(); it.hasNext(); ) {
            String k = it.next();
            m.put(k, toJava(o.opt(k)));
        }
        return m;
    }

    private static Object toJava(Object v) {
        if (v == null || v == JSONObject.NULL) return null;
        if (v instanceof JSONObject) return toMap((JSONObject) v);
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            List<Object> l = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) l.add(toJava(a.opt(i)));
            return l;
        }
        return v;
    }
}
