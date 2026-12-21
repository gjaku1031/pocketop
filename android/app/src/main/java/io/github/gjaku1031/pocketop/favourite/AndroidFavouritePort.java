package io.github.gjaku1031.pocketop.favourite;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.MarkedProcesses;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.guest.GuestFiles;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.gui.GuiService;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * {@link FavouriteRuns} 의 우분투 쪽: 게스트의 {@code pocketop-favourite.py} 를 띄운다.
 * 명령의 글은 로그에 남기지 않는다: 비밀번호나 주소가 들었을 수 있고 문제 보고에 로그가 실린다.
 */
public final class AndroidFavouritePort implements FavouriteRuns.Port {
    /** 프로세스에 하나 ({@link #get}) */
    private static AndroidFavouritePort shared;
    /** 프로세스에 하나 ({@link #runs}) */
    private static FavouriteRuns runs;

    /**
     * 즐겨찾기 타일이 우분투에서 하는 일. 처음 부를 때 만든다. 메인 스레드에서.
     *
     * @return 프로세스에 하나인 것. 실패 글은 폰 머리줄의 경고로 낸다
     */
    public static AndroidFavouritePort get() {
        if (shared == null) shared = new AndroidFavouritePort(AndroidFavouritePort::warn);
        return shared;
    }

    /**
     * 즐겨찾기 타일을 누른 뒤. 처음 부를 때 만든다. 메인 스레드에서.
     *
     * @return 프로세스에 하나인 것
     */
    public static FavouriteRuns runs() {
        if (runs == null) runs = new FavouriteRuns(get());
        return runs;
    }

    /** 폰 머리줄의 잠깐 경고. 아무 스레드에서. 화면이 뜬 적이 없으면(세션이 없으면) 보일 곳이 없다 */
    private static void warn(String text) {
        new Handler(Looper.getMainLooper()).post(() -> {
            io.github.gjaku1031.pocketop.session.Session s = io.github.gjaku1031.pocketop.session.Session.ifMade();
            if (s != null) s.headline().toast(io.github.gjaku1031.pocketop.headline.PhoneHeadline.Toast.WARN, text);
        });
    }
    private static final String TAG = "PocketopFavourite", SCRIPT = "/usr/local/lib/pocketop/pocketop-favourite.py";
    /** 돌린 명령과 그것이 낳은 프로세스의 표시 ({@link MarkedProcesses}) */
    private static final String MARK = "POCKETOP_FAVOURITE";
    /** 까닭을 찾을 만큼만 남기는 출력의 끝 */
    private static final int TAIL = 4096;
    /** 명령이 끝난 뒤 남은 출력을 기다리는 상한: 뒤에 남은 자식이 파이프를 쥐고 있으면 끝이 오지 않는다 */
    private static final long DRAIN_MS = 300;

    /** 고를 앱 하나. picture 는 그림의 게스트 경로나 빈 글 */
    public record App(String id, String name, String picture) { }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Consumer<String> tell;

    /**
     * 우분투에 즐겨찾기 일을 시키는 쪽을 만든다 (게스트의 {@code pocketop-favourite.py}).
     *
     * @param tell 폰 머리줄의 잠깐 알림 (경고)
     */
    public AndroidFavouritePort(Consumer<String> tell) { this.tell = tell; }

    @Override public void tell(String text) { tell.accept(text); }

    @Override public void open(String app, boolean front, Consumer<String> ended) {
        start("open", () -> {
            String why = blocked(true);
            if (why != null) return why;
            List<String> args = new ArrayList<>(List.of("open", app));
            if (front) args.add("front");
            int code = new Guest(args, "").end().code();
            switch (code) {
                case 0: return null;
                case 3: return Texts.get(R.string.favourite_app_gone);
                case 5: return Texts.get(R.string.favourite_app_no_window);
                case 6: return Texts.get(R.string.favourite_no_desktop);
                default: return Texts.get(R.string.favourite_app_not_started);
            }
        }, ended);
    }

    @Override public Runnable command(String command, Consumer<String> ended) {
        String mark = UUID.randomUUID().toString();
        AtomicBoolean stopped = new AtomicBoolean();
        start("command", () -> {
            String why = blocked(false);
            if (why != null) return why;
            if (stopped.get()) return null;   // 뜨기 전에 멈췄다: 표시로 찾을 것이 아직 없다
            End e = new Guest(List.of("command", command), mark).end();
            Log.i(TAG, "명령이 끝남: 끝 코드 " + e.code());
            return FavouriteRuns.why(e.code(), e.output());
        }, ended);
        return () -> {
            stopped.set(true);
            new Thread(() -> MarkedProcesses.end(PHONE, mark::equals), "pocketop-favourite-stop").start();
        };
    }

    /**
     * 데스크탑 메뉴에 나오는 앱들. done 은 메인 스레드에서: 목록, 읽지 못했으면 null 과 까닭
     *
     * @param done 메인 스레드에서 한 번: 앱 목록과 null, 또는 null 과 까닭
     */
    public void apps(BiConsumer<List<App>, String> done) {
        List<App> out = new ArrayList<>();
        start("apps", () -> {
            String why = blocked(false);
            if (why != null) return why;
            for (String[] c : rows("apps", 3)) {
                String name = Favourite.name(c[1]);
                if (name != null) out.add(new App(c[0], name, c[2]));
            }
            return null;
        }, why -> done.accept(why == null ? out : null, why));
    }

    /** 스크립트가 찍은 줄들을 탭으로 나눈 것. 칸의 수가 다른 줄은 버린다 */
    private static List<String[]> rows(String what, int columns) throws IOException, InterruptedException {
        Process p = builder(List.of(what), "").redirectError(new File("/dev/null")).start();
        String text;
        try (InputStream in = p.getInputStream()) { text = new String(GuestFiles.readAll(in), StandardCharsets.UTF_8); }
        int code = p.waitFor();
        if (code != 0) throw new IOException(what + ": 끝 코드 " + code);
        List<String[]> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            String[] c = line.split("\t", -1);
            if (c.length == columns) out.add(c);
        }
        return out;
    }

    private interface Work { String run() throws IOException, InterruptedException; }

    /** 딴 스레드에서 돌리고 결과(까닭이나 null)를 메인 스레드로 */
    private void start(String what, Work work, Consumer<String> ended) {
        new Thread(() -> {
            String why;
            try {
                why = work.run();
            } catch (IOException | InterruptedException e) {
                Log.w(TAG, "하지 못함: " + what, e);
                why = FailureText.text(e);
            }
            String said = why;
            main.post(() -> ended.accept(said));
        }, "pocketop-favourite").start();
    }

    /** 지금 할 수 없는 까닭. 컴포지터에 물어보므로 메인 스레드에서 부르지 않는다 */
    private static String blocked(boolean desktop) {
        String busy = GuestWork.PROCESS.now();
        if (busy != null) return Texts.get(R.string.ubuntu_work_busy, busy);
        GuestState g = GuestState.read();
        if (!g.stage1Done()) return Texts.get(R.string.favourite_no_ubuntu);
        if (!desktop) return null;
        if (!g.desktopUsable()) return Texts.get(R.string.favourite_desktop_missing);
        return GuiService.desktopListening() ? null : Texts.get(R.string.favourite_no_desktop);
    }

    private static ProcessBuilder builder(List<String> args, String mark) {
        List<String> all = new ArrayList<>(args);
        all.add(0, SCRIPT);
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/python3", all.toArray(new String[0]));
        pb.redirectInput(new File("/dev/null"));
        LinuxRuntime.bindPhoneFiles(pb.environment());   // 사용자가 정한 앱·명령이다: 터미널에서 돌린 것과 같게
        pb.environment().put("LANG", GuestLanguage.lang());
        pb.environment().put("XDG_RUNTIME_DIR", "/run/pocketop");
        pb.environment().put("POCKETOP_DESKTOP_UP", GuiService.desktopListening() ? "1" : "0");
        if (!mark.isEmpty()) pb.environment().put(MARK, mark);
        return pb;
    }

    private record End(int code, String output) { }

    /** 띄운 명령 하나. 출력은 끝만 남기고 버린다: 오래 도는 서버가 폰을 채우지 않게 */
    private static final class Guest {
        private final Process p;
        private final StringBuffer tail = new StringBuffer();
        private final Thread reader;

        Guest(List<String> args, String mark) throws IOException {
            p = builder(args, mark).redirectErrorStream(true).start();
            // 명령이 끝나도 파이프가 닫힐 때까지 읽는다: 먼저 닫으면 뒤에 남겨 둔 프로그램이 글을 찍다가 죽는다
            reader = new Thread(this::read, "pocketop-favourite-output");
            reader.setDaemon(true);
            reader.start();
        }

        private void read() {
            byte[] b = new byte[2048];
            java.io.ByteArrayOutputStream kept = new java.io.ByteArrayOutputStream();
            try (InputStream in = p.getInputStream()) {
                for (int n; (n = in.read(b)) > 0; ) {
                    kept.write(b, 0, n);
                    byte[] all = kept.toByteArray();
                    if (all.length > TAIL) {
                        kept.reset();
                        kept.write(all, all.length - TAIL, TAIL);
                        all = kept.toByteArray();
                    }
                    String s = new String(all, StandardCharsets.UTF_8);
                    synchronized (tail) { tail.setLength(0); tail.append(s); }
                }
            } catch (IOException e) {
                Log.i(TAG, "출력이 끊김");
            }
        }

        End end() throws InterruptedException {
            int code = p.waitFor();
            reader.join(DRAIN_MS);
            synchronized (tail) { return new End(code, tail.toString()); }
        }
    }

    private static final MarkedProcesses.Phone PHONE = new MarkedProcesses.Phone() {
        @Override public List<Integer> marked(Predicate<String> mark) { return MarkedProcesses.find(Paths.get("/proc"), MARK, mark); }
        @Override public void signal(int pid, boolean kill) { android.os.Process.sendSignal(pid, kill ? android.os.Process.SIGNAL_KILL : 15); }
        @Override public void pause(long ms) { SystemClock.sleep(ms); }
    };
}
