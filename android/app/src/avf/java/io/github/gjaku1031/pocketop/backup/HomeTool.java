package io.github.gjaku1031.pocketop.backup;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 우분투의 {@code pocketop-home} (vm/session/import) 을 부른다. 낱말과 답의 꼴은 그 파일의 머리에 있다 */
final class HomeTool implements HomeSender.Target {
    /** 우분투에서 프로그램을 root 로 띄운다. 운영은 relay, 시험은 컨테이너의 relay */
    interface Programs {
        /**
         * @param argv 프로그램과 인자
         */
        Process start(List<String> argv) throws IOException;
    }

    private static final String TAG = Backup.TAG;

    private final Programs programs;
    private final String path;
    /** 지금 받고 있는 도막 */
    private Run now;
    /** 옮기고 있는 백업의 이름표 ({@link #start}) */
    private String id;

    /** @param path 우분투에서 pocketop-home 이 있는 자리 */
    HomeTool(Programs programs, String path) {
        this.programs = programs;
        this.path = path;
    }

    /** 띄운다. 오류 출력은 로그로 가고 마지막 줄을 남긴다 */
    private final class Run implements AutoCloseable {
        final Process p;
        private final Thread errors;
        private volatile String lastError = "";

        Run(String... args) throws IOException {
            List<String> argv = new ArrayList<>(List.of(path));
            argv.addAll(List.of(args));
            p = programs.start(argv);
            errors = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                    for (String l; (l = r.readLine()) != null; ) {
                        Log.w(TAG, "우분투: " + l);
                        lastError = l;
                    }
                } catch (IOException e) {
                    Log.w(TAG, "우분투의 오류 출력이 끊김: " + e);
                }
            }, "pocketop-home-errors");
            errors.setDaemon(true);
            errors.start();
        }

        /** 끝나기를 기다린다. @return 0 으로 끝났나 */
        boolean ended() throws IOException {
            try {
                int code = p.waitFor();
                errors.join(5_000);
                return code == 0;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException();
            }
        }

        JSONObject answer(Consumer<JSONObject> each) throws IOException {
            JSONObject last = null;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) {
                    last = json(l);
                    if (last != null && each != null) each.accept(last);
                }
            }
            boolean ok = ended();
            if (last != null && last.has("error")) throw failure(last);
            if (!ok || last == null) throw new ShownFailure(() -> Texts.get(R.string.import_ubuntu_failed));
            return last;
        }

        @Override public void close() { p.destroy(); }
    }

    private static JSONObject json(String line) {
        try {
            return new JSONObject(line);
        } catch (JSONException e) {
            Log.w(TAG, "우분투의 답이 이상함: " + line);
            return null;
        }
    }

    /** 우분투가 까닭을 말한 실패. 이것이 아니면 (끊김) 어디까지 됐는지 모른다 */
    private static final class Answered extends ShownFailure {
        Answered(java.util.function.Supplier<String> text) { super(text); }
    }

    private static ShownFailure failure(JSONObject o) {
        String why = o.optString("error");
        Log.w(TAG, "우분투에서 안 됨: " + o);
        if (why.equals("space") && o.has("need")) return new Answered(() -> Texts.get(R.string.import_home_full, o.optLong("need") >> 20, o.optLong("free") >> 20));
        int text = why.equals("space") ? R.string.import_disk_full : why.equals("busy") ? R.string.import_busy : why.equals("network") ? R.string.import_no_network
                : why.equals("packages") ? R.string.import_packages_failed : why.equals("running") ? R.string.import_running
                : why.equals("swapped") ? R.string.import_swap_cut : R.string.import_ubuntu_failed;
        return new Answered(() -> Texts.get(text));
    }

    /** 입력 없이 부르고 답 한 줄을 받는다 */
    JSONObject ask(String... args) throws IOException {
        try (Run r = new Run(args)) {
            r.p.getOutputStream().close();
            return r.answer(null);
        }
    }

    // ================= 들여오기 =================
    /**
     * 새 홈의 자리를 만들거나 앞의 것을 잇는다. 뒤의 낱말들은 이 백업의 것으로 간다.
     *
     * @param id    같은 백업 파일인지 알아보는 이름 ({@link Backup.Archive#id})
     * @param bytes 새 홈이 차지할 크기
     * @return {@code done} 이미 온 항목 수, {@code need} 앞으로 더 쓸 바이트
     */
    JSONObject start(String id, long bytes) throws IOException {
        this.id = id;
        return ask("start", id, Long.toString(bytes));
    }

    /**
     * ubuntu 의 프로그램을 닫고 홈을 바꾼다.
     *
     * @return 쓰던 홈을 둔 폴더의 이름. 두지 않았으면 null
     * @throws IOException 안 됐다. 바뀌었는지 모르거나 이미 바뀌었으면 그렇다고 말하는 글이고, 아니면 쓰던 홈은 그대로다
     */
    String swap() throws IOException {
        try {
            JSONObject o = ask("swap", id);
            return o.isNull("kept") ? null : o.optString("kept");
        } catch (Answered e) {
            throw e;
        } catch (IOException e) {
            throw new ShownFailure(() -> Texts.get(R.string.import_swap_cut), e);
        }
    }

    @Override public OutputStream open() throws IOException {
        Run r = new Run("take", id);
        now = r;
        return r.p.getOutputStream();
    }

    @Override public void saved(long items) throws IOException {
        try (Run r = now) {
            r.p.getOutputStream().close();
            r.answer(null);
        }
        now = null;
        ask("mark", id, Long.toString(items));
    }

    @Override public void stop() {
        if (now == null) return;
        try {
            now.p.getOutputStream().close();
        } catch (IOException ignored) {
            // 이미 끊겼으면 우분투 쪽도 끝난다
        }
        now.close();
        now = null;
    }

    /** 받던 tar 가 먼저 안 됐다고 했으면 그 까닭: 보내던 쪽은 '프로그램이 끝났다' 밖에 모른다 */
    IOException why(IOException sending) {
        Run r = now;
        if (r == null || r.p.isAlive()) return sending;
        try {
            r.answer(null);
            return sending;
        } catch (IOException e) {
            return e instanceof ShownFailure ? e : sending;
        }
    }

    /** 이 꾸러미들 가운데 우분투에 없는 것. 사람이 직접 깐 것의 목록에는 우분투의 뼈대도 섞여 있다 */
    List<String> absent(List<String> names) throws IOException {
        List<String> out = new ArrayList<>();
        for (String n : new String(read(String.join("\n", names).getBytes(StandardCharsets.UTF_8), "absent"), StandardCharsets.UTF_8).split("\n")) if (!n.isEmpty()) out.add(n);
        return out;
    }

    /**
     * 저장소를 더하고 꾸러미를 깐다.
     *
     * @param want 저장소와 이름 ({@link ImportReport#want})
     * @param step 진행
     * @return 깔린 것과 안 깔린 것
     */
    JSONObject install(JSONObject want, Consumer<JSONObject> step) throws IOException {
        try (Run r = new Run("install")) {
            try (OutputStream in = r.p.getOutputStream()) {
                in.write(want.toString().getBytes(StandardCharsets.UTF_8));
            }
            return r.answer(step);
        }
    }

    // ================= 내보내기 =================
    /** 답이 글이나 이름들인 것 ({@code packages}, {@code candidates}, {@code show PATH}) */
    byte[] read(String... args) throws IOException { return read(new byte[0], args); }

    private byte[] read(byte[] input, String... args) throws IOException {
        try (Run r = new Run(args)) {
            try (OutputStream in = r.p.getOutputStream()) {
                in.write(input);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            rest(r.p.getInputStream(), out);
            if (!r.ended()) throw failed(r);
            return out.toByteArray();
        }
    }

    /** 끝까지 읽는다. InputStream.transferTo 는 안드로이드 13 부터다. to 가 null 이면 버린다 */
    private static void rest(InputStream in, OutputStream to) throws IOException {
        byte[] buf = new byte[1 << 14];
        for (int n; (n = in.read(buf)) >= 0; ) if (to != null) to.write(buf, 0, n);
    }

    interface Tar { void read(InputStream tar) throws IOException; }

    /** 홈과 paths 를 담은 tar 를 읽는다. to 가 돌아온 뒤 우분투 쪽도 잘 끝났는지 본다 */
    void write(byte[] paths, Tar to) throws IOException {
        try (Run r = new Run("write")) {
            try (OutputStream in = r.p.getOutputStream()) {
                in.write(paths);
            }
            IOException cut = null;
            try {
                to.read(r.p.getInputStream());
                // tar 는 끝 표시 뒤에도 덩어리를 채워 쓴다: 다 읽어야 우분투 쪽이 끝난다
                rest(r.p.getInputStream(), null);
            } catch (IOException e) {
                if (r.p.isAlive()) throw e;   // 받는 쪽(폰의 파일)이 안 됐다
                cut = e;
            }
            if (!r.ended()) throw failed(r);
            if (cut != null) throw cut;
        }
    }

    private static IOException failed(Run r) {
        JSONObject o = r.lastError.startsWith("{") ? json(r.lastError) : null;
        return o != null && o.has("error") ? failure(o) : new ShownFailure(() -> Texts.get(R.string.import_ubuntu_failed));
    }
}
