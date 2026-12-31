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
    /** 우분투에서 프로그램을 띄운다. 운영은 relay, 시험은 컨테이너의 relay */
    interface Programs {
        /**
         * @param user 누구로 도나 ({@code root}, {@code ubuntu})
         * @param argv 프로그램과 인자
         */
        Process start(String user, List<String> argv) throws IOException;
    }

    private static final String TAG = Backup.TAG, PATH = "/run/pocketop/bin/pocketop-home";

    private final Programs programs;
    /** 지금 받고 있는 도막 */
    private Run now;

    HomeTool(Programs programs) { this.programs = programs; }

    /** 띄운다. 오류 출력은 로그로 가고 마지막 줄을 남긴다 */
    private final class Run implements AutoCloseable {
        final Process p;
        private final Thread errors;
        private volatile String lastError = "";

        Run(String... args) throws IOException {
            List<String> argv = new ArrayList<>(List.of(PATH));
            argv.addAll(List.of(args));
            p = programs.start("root", argv);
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

    private static ShownFailure failure(JSONObject o) {
        String why = o.optString("error");
        Log.w(TAG, "우분투에서 안 됨: " + o);
        if (why.equals("space") && o.has("need")) return new ShownFailure(() -> Texts.get(R.string.import_home_full, o.optLong("need") >> 20, o.optLong("free") >> 20));
        int text = why.equals("space") ? R.string.import_disk_full : why.equals("busy") ? R.string.import_busy : why.equals("network") ? R.string.import_no_network
                : why.equals("packages") ? R.string.import_packages_failed : R.string.import_ubuntu_failed;
        return new ShownFailure(() -> Texts.get(text));
    }

    /** 입력 없이 부르고 답 한 줄을 받는다 */
    JSONObject ask(String... args) throws IOException {
        try (Run r = new Run(args)) {
            r.p.getOutputStream().close();
            return r.answer(null);
        }
    }

    // ================= 들여오기 =================
    @Override public OutputStream open() throws IOException {
        Run r = new Run("take");
        now = r;
        return r.p.getOutputStream();
    }

    @Override public void saved(long items) throws IOException {
        try (Run r = now) {
            r.p.getOutputStream().close();
            r.answer(null);
        }
        now = null;
        ask("mark", Long.toString(items));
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
    /** 답이 글이나 이름들인 것 ({@code packages}, {@code candidates}) */
    byte[] read(String what) throws IOException {
        try (Run r = new Run(what)) {
            r.p.getOutputStream().close();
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

    // ================= 글 =================
    /** 새 홈 안의 파일에 글을 쓴다. ubuntu 로: 홈 아래에는 root 로 쓰지 않는다 (링크를 따라간다) */
    void note(String folder, String name, String text) throws IOException {
        Process p = programs.start("ubuntu", List.of("sh", "-c", "cd && mkdir -p -- \"$1\" && cat > \"$1/$2\"", "sh", folder, name));
        try {
            try (OutputStream in = p.getOutputStream()) {
                in.write(text.getBytes(StandardCharsets.UTF_8));
            }
            if (p.waitFor() != 0) throw new IOException("글을 쓰지 못함: " + name);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new java.io.InterruptedIOException();
        } finally {
            p.destroy();
        }
    }
}
