package io.github.gjaku1031.pocketop.report;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 크래시 보고가 폰에 남기는 파일 (#23): {@code raw/} 는 죽는 순간의 기록(가리기 전), {@code out/} 은 보낼 보고(가린 뒤), {@code state.json} 은 장부.
 * {@link #keep} 은 우리 프로세스 어디서나, 나머지는 메인 프로세스의 한 스레드에서만 부른다. 백업에 담지 않는다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class CrashBox {
    /** 앱이 뜨자마자 거듭 죽을 때 쌓이는 기록의 상한 */
    static final int RAW = 5;

    /** 기록 하나로 보고를 만들어 보는 횟수. 마지막에는 꼭 있어야 할 것만 담는다 ({@link CrashSender}) */
    static final int TRIES = 3;

    /** 답을 듣지 못한 채 보고 하나를 보내는 횟수. 서버는 받았을 수 있다: 거듭 보내면 같은 보고가 쌓이고 그 번호는 아무도 모른다 */
    static final int SENDS = 3;

    private final File raw, out, state;

    CrashBox(File dir) {
        raw = new File(dir, "raw");
        out = new File(dir, "out");
        state = new File(dir, "state.json");
    }

    // ================= 죽는 순간 =================
    /** 죽어 가는 프로세스에서. 파일 하나만 쓴다 */
    void keep(Crash c, int pid) throws IOException, JSONException {
        if (files(raw).size() >= RAW) return;
        write(new File(raw, c.at() + "-" + pid), c.save());
    }

    /** 안드로이드가 적어 둔 네이티브 크래시도 같은 자리에 둔다: 보고를 만들다 죽어도 남게 */
    void keepNative(Crash c) throws IOException, JSONException { write(new File(raw, c.at() + "-native"), c.save()); }

    /** 남은 기록. 오래된 것부터 */
    List<File> raw() { return files(raw); }

    /** 꺼낸 기록. 보고를 만들었으면 file 을 지운다 */
    record Raw(File file, Crash crash, boolean last) { }

    /**
     * 기록 하나를 꺼낸다. 읽기 앞에 몇 번째인지를 파일 이름에 적는다: 앱이 켜지자마자 거듭 죽으면 다음에 이어서 하고,
     * 이 기록을 다루다가 죽는 것이면 {@link #TRIES} 번에서 멈춘다.
     *
     * @return 더 해 보지 않거나 읽을 수 없으면 지우고 null
     */
    Raw take(File f) throws IOException {
        int tries = tries(f);
        if (tries >= TRIES) {
            f.delete();
            return null;
        }
        File now = next(f);
        move(f, now);
        try {
            return new Raw(now, Crash.read(read(now)), tries + 1 == TRIES);
        } catch (JSONException | IllegalArgumentException e) {   // 쓰다가 끊긴 기록
            now.delete();
            return null;
        }
    }

    // ================= 보낼 보고 =================
    void put(CrashReport r, String signature) throws IOException { write(new File(out, r.at() + "-" + signature), r.text()); }

    /** 보낼 보고 파일. 오래된 것부터 */
    List<File> waiting() { return files(out); }

    static CrashReport open(File f) throws IOException {
        try {
            return CrashReport.saved(read(f));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** 폰에 남은 기록과 보낼 보고를 모두 지운다 */
    void clear() {
        for (File d : new File[]{raw, out}) for (File f : files(d)) f.delete();
    }

    // ================= 장부 =================
    /** 만든 보고의 서명과 때 */
    record Made(String signature, long at) { }

    static final class State {
        /** 지난번에 볼 때 동의가 켜져 있었다 */
        boolean on;
        /** 이때까지의 네이티브 크래시는 보았다 */
        long seen;
        /** 서버가 이때까지 보내지 말라고 했다 */
        long after;
        /** 지난번에 돌던 앱의 판. 업데이트 앞에 죽은 것은 그 판의 크래시다 */
        Crash.App version;
        final List<Made> made = new ArrayList<>();
        final List<SentCrash> sent = new ArrayList<>();
    }

    State state() {
        State s = new State();
        try {
            JSONObject o = new JSONObject(read(state));
            s.on = o.getBoolean("on");
            s.seen = o.getLong("seen");
            s.after = o.getLong("after");
            s.version = o.has("app") ? Crash.App.of(o.getJSONObject("app")) : null;
            JSONArray made = o.getJSONArray("made"), sent = o.getJSONArray("sent");
            for (int n = 0; n < made.length(); n++) s.made.add(new Made(made.getJSONObject(n).getString("signature"), made.getJSONObject(n).getLong("at")));
            for (int n = 0; n < sent.length(); n++) {
                JSONObject e = sent.getJSONObject(n);
                s.sent.add(new SentCrash(e.getString("id"), e.getString("kind"), e.getLong("at"), e.getLong("sent")));
            }
            return s;
        } catch (IOException | JSONException e) {
            return new State();   // 처음이거나 깨졌다: 동의가 꺼져 있던 것으로 보아 지난 크래시를 보내지 않는다
        }
    }

    void save(State s) throws IOException {
        try {
            JSONArray made = new JSONArray(), sent = new JSONArray();
            for (Made m : s.made) made.put(new JSONObject().put("signature", m.signature).put("at", m.at));
            for (SentCrash e : s.sent) sent.put(new JSONObject().put("id", e.id()).put("kind", e.kind()).put("at", e.at()).put("sent", e.sent()));
            JSONObject o = new JSONObject().put("on", s.on).put("seen", s.seen).put("after", s.after).put("made", made).put("sent", sent);
            if (s.version != null) o.put("app", s.version.json());
            write(state, o.toString());
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    // ================= 파일 =================
    /** 몇 번 해 보았는지는 이름 끝에 있다: "때-이름" 은 처음, "때-이름.2" 는 두 번 */
    static int tries(File f) {
        int dot = f.getName().indexOf('.');
        return dot < 0 ? 0 : Integer.parseInt(f.getName().substring(dot + 1));
    }

    /** 한 번 더 해 본 이름 */
    static File next(File f) {
        int dot = f.getName().indexOf('.');
        return new File(f.getParentFile(), (dot < 0 ? f.getName() : f.getName().substring(0, dot)) + "." + (tries(f) + 1));
    }

    static void move(File from, File to) throws IOException { Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }

    /** 이름 앞이 때라 이름의 차례가 때의 차례다. 쓰다 만 것은 빼고 */
    private static List<File> files(File dir) {
        File[] all = dir.listFiles((d, name) -> !name.endsWith(".tmp"));
        if (all == null) return List.of();
        Arrays.sort(all);
        return Arrays.asList(all);
    }

    private static String read(File f) throws IOException { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8); }

    /** 반쯤 쓴 파일을 남기지 않는다 */
    private static void write(File f, String text) throws IOException {
        Files.createDirectories(f.getParentFile().toPath());
        File tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        move(tmp, f);
    }
}
