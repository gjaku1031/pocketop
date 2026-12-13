package io.github.gjaku1031.pocketop.report;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 남은 크래시를 보고로 만들어 보낸다 (#23, ADR-0056). 동의가 꺼져 있으면 폰에 남은 것을 지우기만 한다.
 * 한 스레드에서만 부른다. 폰의 것은 {@link Port} 로 읽는다 (단위 시험).
 */
final class CrashSender {
    static final long DAY = 24 * 3_600_000L;
    /** 서버가 보고를 두는 동안. 지나면 번호도, 못 보낸 보고도 버린다 */
    static final long KEPT = 30 * DAY;
    /** 하루에 만드는 보고의 상한. 같은 크래시는 하루에 하나다 */
    static final int A_DAY = 5;
    /** 네이티브 크래시의 기록은 프로세스가 죽은 조금 뒤에 붙는다. 이만큼은 기다린다 */
    static final long TRACE_WAIT = 60_000;
    /** 서버가 때를 말하지 않으면, 그리고 너무 먼 때를 말하면 */
    private static final long WAIT = 3_600_000, WAIT_MOST = DAY;

    /** 앞단(Cloudflare)이 서버의 답을 듣지 못했다는 답: 서버는 받았을 수 있다 */
    private static final Set<Integer> UNSURE = Set.of(504, 520, 524);

    /** 안드로이드가 적어 둔 네이티브 크래시 하나 */
    interface Exit {
        long at();
        /** 패키지를 뺀 프로세스 이름 */
        String process();
        /** 안드로이드가 적은 설명 한 줄 */
        String status();
        /** 스택. 아직 없거나 주지 않는 판이면 null */
        String trace();
        /** 기록이 없을 때 대신 쓸 크래시 로그 ({@link LogPick#nativeCrash}). 없으면 빈 글 */
        String log();
    }

    /** 이 폰의 것 */
    interface Port {
        boolean agreed();
        long now();
        Crash.App version();
        /** 이 판을 깐 때 */
        long installedAt();
        List<Exit> nativeExits();
        /** @param least 얼른 얻는 것만: 앱이 켜지자마자 거듭 죽어 다 모을 틈이 없었다 */
        CrashReport.Facts facts(Crash c, boolean least);
        Redactor redactor();
    }

    private final CrashBox box;
    private final ReportServer server;
    private final Port port;

    CrashSender(CrashBox box, ReportServer server, Port port) {
        this.box = box;
        this.server = server;
        this.port = port;
    }

    /** @return 기록이 아직 붙지 않은 크래시가 있다: {@link #TRACE_WAIT} 뒤에 다시 부른다 */
    boolean look() throws IOException {
        CrashBox.State s = box.state();
        long now = port.now();
        boolean agreed = port.agreed();
        s.sent.removeIf(e -> now - e.sent() > KEPT);
        s.made.removeIf(m -> Math.abs(now - m.at()) > DAY);
        if (!agreed || !s.on) {
            // 꺼져 있던 동안의 크래시는 나중에 켜도 보내지 않는다
            box.clear();
            s.on = agreed;
            s.seen = now;
            s.version = port.version();
            box.save(s);
            return false;
        }
        boolean waits = gather(s, now);
        s.version = port.version();
        box.save(s);
        send(s, now);
        return waits;
    }

    // ================= 만들기 =================
    private boolean gather(CrashBox.State s, long now) throws IOException {
        boolean waits = natives(s, now);
        for (File f : box.raw()) {
            CrashBox.Raw r = box.take(f);
            if (r == null) continue;
            Crash c = r.crash();
            String sign = c.signature();
            if (s.made.size() >= A_DAY || s.made.stream().anyMatch(m -> m.signature().equals(sign))) {
                Log.i(AndroidReport.TAG, "크래시 보고를 만들지 않음 (하루 한도): " + c.kind().id + " " + sign);
            } else {
                try {
                    box.put(CrashReport.of(c, port.facts(c, r.last()), port.redactor()), sign);
                } catch (JSONException | RuntimeException e) {   // 하나가 안 돼도 나머지는 만든다
                    Log.w(AndroidReport.TAG, "크래시 보고를 만들지 못함", e);
                    continue;
                }
                s.made.add(new CrashBox.Made(sign, now));
                box.save(s);   // 기록을 지우기 앞에: 여기서 죽어도 같은 보고를 또 만들지 않게
                Log.i(AndroidReport.TAG, "크래시 보고를 만듦: " + c.kind().id + " " + sign);
            }
            r.file().delete();
        }
        return waits;
    }

    /** 새 네이티브 크래시를 기록으로 옮긴다 */
    private boolean natives(CrashBox.State s, long now) throws IOException {
        List<Exit> exits = new ArrayList<>(port.nativeExits());
        exits.sort(Comparator.comparingLong(Exit::at));
        for (Exit e : exits) {
            if (e.at() <= s.seen) continue;
            String trace = e.trace();
            if (trace == null && Math.abs(now - e.at()) < TRACE_WAIT) return true;
            Crash.App was = e.at() < port.installedAt() && s.version != null ? s.version : port.version();
            try {
                box.keepNative(new Crash(Crash.Kind.NATIVE, e.at(), e.process(), "", was, trace != null ? trace : e.status() + "\n" + e.log()));
            } catch (JSONException x) {
                Log.w(AndroidReport.TAG, "네이티브 크래시를 적어 두지 못함", x);
            }
            s.seen = e.at();
            box.save(s);
        }
        return false;
    }

    // ================= 보내기 =================
    private void send(CrashBox.State s, long now) throws IOException {
        for (File f : box.waiting()) {
            if (now < s.after && s.after - now <= WAIT_MOST) return;   // 시계가 뒤로 갔으면 기다리지 않는다
            if (!port.agreed()) return;   // 보내는 사이에 껐다: 다음에 볼 때 지운다
            if (CrashBox.tries(f) >= CrashBox.SENDS) {
                Log.w(AndroidReport.TAG, "크래시 보고를 버림: " + CrashBox.SENDS + "번 보냈지만 답을 듣지 못함");
                f.delete();
                continue;
            }
            CrashReport r;
            try {
                r = CrashBox.open(f);
                if (now - r.at() > KEPT) throw new IOException();
            } catch (IOException | RuntimeException e) {
                f.delete();   // 깨졌거나 너무 오래됐다
                continue;
            }
            ReportServer.Answer a;
            File sent = CrashBox.next(f);   // 보내기 앞에 센다: 서버가 받은 뒤 답을 적기 전에 앱이 죽으면 켤 때마다 또 간다
            try {
                a = server.send(r.bytes(), () -> CrashBox.move(f, sent));
                if (a.status() == 413) a = server.send(r.fit(CrashReport.SMALL_BYTES).bytes(), () -> { });
            } catch (JSONException e) {
                sent.delete();
                continue;
            } catch (IOException e) {
                Log.w(AndroidReport.TAG, "크래시 보고를 보내지 못함, 나중에 다시", e);
                return;
            }
            Log.i(AndroidReport.TAG, "크래시 보고의 답: " + a.status());
            if (a.status() == 429 || a.status() >= 500) {
                if (!UNSURE.contains(a.status())) CrashBox.move(sent, f);   // 받지 않았다고 했다: 세지 않는다
                s.after = now + (a.retryAfter() < 0 ? WAIT : Math.min(WAIT_MOST, a.retryAfter() * 1000));
                box.save(s);
                return;
            }
            if (a.status() == 201 && a.id() != null) s.sent.add(new SentCrash(a.id(), r.kind(), r.at(), now));
            box.save(s);   // 번호를 적은 뒤에 지운다: 번호를 잃으면 다시 알 길이 없다
            sent.delete();
        }
    }

    // ================= 화면 =================
    /** 서버에 있는 내 보고와 아직 보내지 못한 수. 새것이 앞 */
    record Mine(List<SentCrash> sent, int waiting) { }

    Mine mine() {
        List<SentCrash> sent = new ArrayList<>(box.state().sent);
        sent.removeIf(e -> port.now() - e.sent() > KEPT);
        sent.sort(Comparator.comparingLong(SentCrash::sent).reversed());
        return new Mine(sent, box.waiting().size());
    }

    /** @return 서버에서 지웠다 */
    boolean delete(String id) throws IOException {
        if (!server.delete(id)) return false;
        CrashBox.State s = box.state();
        s.sent.removeIf(e -> e.id().equals(id));
        box.save(s);
        return true;
    }

    @NotShown("디버그 인텐트의 답")
    String describe() {
        CrashBox.State s = box.state();
        return "동의 " + (port.agreed() ? "켬" : "끔") + ", 기다리는 보고 " + box.waiting().size() + ", 오늘 만든 보고 " + s.made.size() + ", 보낸 보고 " + s.sent.size();
    }
}
