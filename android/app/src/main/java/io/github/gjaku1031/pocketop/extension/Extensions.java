package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.guest.Trees;
import io.github.gjaku1031.pocketop.mcp.Phone;
import io.github.gjaku1031.pocketop.notice.DeckRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 확장을 까는 차례 (규격 5.1, ADR-0041). 프로세스에 하나이고 일도 한 번에 하나다.
 * <ol>
 * <li>묶음을 앱의 폴더에 풀고 검사한다. 아직 게스트에 풀지 않는다.</li>
 * <li>이 폰에 맞는지({@link Fit}), 깔린 것과 겹치지 않는지(엔진의 {@code check}) 본다. 여기까지는 바꾼 것이 없다.</li>
 * <li>폰 모달로 묻는다({@link Consent}). 허용은 {@link Notices#allow} 하나라 생체 확인을 지난다.</li>
 * <li>허용받은 묶음의 해시를 주며 엔진의 {@code install} 을 부른다. 엔진은 설치 폴더에 복사된 것이 그 묶음일 때만 깐다.</li>
 * </ol>
 * 엔진의 {@code install} 을 부르는 자리는 {@link #allowed} 하나다. 묻지 않고 닿는 길을 만들지 않는다.
 * 폰의 것은 {@link Port} 뒤에 있어 안드로이드 없이 돈다 (단위 시험).
 */
public final class Extensions {
    static final String TAG = "DeckExtension";
    /** 게스트 홈에서 엔진의 기록이 있는 자리 (ext_engine.py 의 ENG) */
    private static final String RECORDS = ".local/state/pocketop/engine/records";
    /** 확인창을 열어 두는 시간. 기다리는 동안 다른 확장 일과 종료 타일이 막히므로 끝이 있어야 한다. 명령의 허용과 같은 값이다 */
    private static final long WAIT_MS = TimeUnit.MINUTES.toMillis(Phone.WAIT_MINUTES);

    /** 폰의 것 (운영은 {@link AndroidExtensionPort}, 시험은 가짜). 일하는 스레드에서 부른다 */
    public interface Port extends GuestEngine.Guest {
        /** 스키마 파일의 내용 */
        byte[] schema() throws IOException;
        Fit.Device device();
        Bundle.Images images();
        /** 풀고 검사하는 동안 쓰는 앱의 폴더. 게스트에서도 같은 경로로 보여야 한다 */
        File work();
        /** 게스트 홈의 폰 쪽 자리 */
        File guestHome();
        /** 우분투를 통째로 다루는 다른 일(우분투 설치, 백업)이 돌고 있으면 그 이름, 아니면 null */
        String otherWork();
        /** 확장이 선언하지 못하는 앱의 파일의 목록을 게스트에 쓴다 (규격 6장) */
        void writeOwnedFiles() throws IOException;
        /** 화면이 꺼져도 하던 일을 마치게 한다. 돌려준 것을 부르면 놓는다 */
        Runnable awake();
    }

    /** 묶음이 든 tar.gz. 연 쪽이 닫는다 */
    public interface Archive { InputStream open() throws IOException; }

    /**
     * 설치의 끝.
     *
     * @param title 한 줄: 됐는지, 안 됐으면 까닭
     * @param lines 더 알릴 것 (선언 밖에 쓴 파일, 남긴 파일, 되돌렸다는 말)
     */
    public record Result(boolean installed, String title, List<String> lines) { }

    private final Port port;
    private final Notices notices;
    private final GuestEngine engine;
    /** 아래 넷은 this 잠금 */
    private boolean busy, cancelled;
    /** 확인창의 답을 기다리는 스레드 */
    private Thread asking;
    /** 그만두기가 멈출 수 있는 엔진 */
    private Process process;

    public Extensions(Port port, Notices notices) {
        this.port = port;
        this.notices = notices;
        this.engine = new GuestEngine(port);
    }

    // ================= 한 번에 하나 =================
    private synchronized boolean begin() {
        if (busy) return false;
        busy = true;
        cancelled = false;
        return true;
    }

    private void end() {
        clean();
        synchronized (this) { busy = false; }
    }

    private void clean() {
        try { Trees.removeTree(port.work()); } catch (IOException e) { Log.w(TAG, "풀어 둔 묶음을 지우지 못함", e); }
    }

    /** 확장을 깔거나 되돌리고 있다 (확인창을 열어 둔 때도). 종료 타일과 우분투 설치가 기다린다 */
    public synchronized boolean busy() { return busy; }

    /**
     * 하던 설치를 그만둔다. 확인창이 떠 있으면 거두고, 엔진이 돌고 있으면 깔기 전으로 되돌리게 한다.
     * 다 깔린 뒤에 온 것은 늦은 것이라 설치는 된 것으로 끝나고, 되돌리기는 그만둘 수 없다 (규격 5.1). 도는 것이 없으면 false
     */
    public synchronized boolean cancel() {
        if (!busy) return false;
        cancelled = true;
        if (process != null) process.destroy();
        if (asking != null) asking.interrupt();
        return true;
    }

    private synchronized void checkCancelled() throws InterruptedException { if (cancelled) throw new InterruptedException("그만둠"); }

    /** 묻고 답을 기다린다 */
    private Outcome ask(DeckRequest r) throws InterruptedException {
        synchronized (this) {
            checkCancelled();
            asking = Thread.currentThread();
        }
        try {
            return notices.ask(r, WAIT_MS).outcome();
        } finally {
            synchronized (this) {
                asking = null;
                Thread.interrupted();   // 답과 같은 때에 온 그만두기: cancelled 로 남아 있다
            }
        }
    }

    /** 그만둘 수 있는 엔진 일 */
    private GuestEngine.Answer engine(String... args) throws IOException, InterruptedException {
        checkCancelled();
        try {
            return engine.run(out(), p -> {
                synchronized (this) {
                    process = p;
                    if (cancelled) p.destroy();   // 띄우는 사이에 왔다
                }
            }, args);
        } finally {
            synchronized (this) { process = null; }
        }
    }

    /** 끊긴 일 되돌리기. 그만둘 수 없다 */
    private GuestEngine.Answer undo() throws IOException, InterruptedException { return engine.run(out(), p -> { }, "recover"); }

    private File out() { return new File(port.work(), "engine.out"); }

    // ================= 설치 =================
    /** 묻고 깐다. 다 끝날 때까지 돌아오지 않는다: 메인 스레드에서 부르지 않는다 */
    public Result install(Archive archive, Origin from) {
        if (!begin()) return refused(Texts.get(R.string.ext_why_busy));
        try {
            return run(archive, from);
        } catch (BadManifestException e) {
            Log.w(TAG, "묶음이 규격에 맞지 않음", e);
            return refused(Fit.BROKEN.get());
        } catch (InterruptedException e) {
            return refused(Texts.get(R.string.ext_why_cancelled));
        } catch (IOException e) {
            Log.w(TAG, "확장 설치 실패", e);
            return refused(FailureText.text(e));
        } finally {
            end();
        }
    }

    private Result run(Archive archive, Origin from) throws IOException, InterruptedException {
        String other = port.otherWork();
        if (other != null) return refused(Texts.get(R.string.ext_why_other_work, other));
        // 1 풀고 검사
        clean();   // 지난번에 앱이 꺼지며 남은 것
        File into = new File(port.work(), "bundle");
        Files.createDirectories(into.toPath());
        Bundle bundle;
        try (InputStream in = archive.open()) { bundle = Bundle.open(BundleArchive.unpack(in, into)); }
        String digest = bundle.digest();   // 이 뒤에 바뀐 파일은 엔진이 이 값과 견주어 알아챈다. 아래에서 읽는 manifest 는 이 해시에 든 그 바이트다
        ManifestReader reader = new ManifestReader(port.schema());
        Object json = StrictJson.parse(bundle.manifest());
        // 2 맞는지
        ManifestReader.Head head = reader.head(json);
        Fit.Device device = port.device();
        if (!Fit.readable(device.appVersion())) Log.w(TAG, "앱의 판 " + device.appVersion() + " 을 읽을 수 없어 minAppVersion " + head.minAppVersion() + " 을 보지 않음");
        ShownText misfit = Fit.head(head, device);
        if (misfit != null) return refused(misfit.get());
        Manifest m = reader.full(json);
        List<Problem> problems = bundle.check(m, port.images());
        if (!problems.isEmpty()) throw new BadManifestException(problems);
        misfit = Fit.rest(m, from, device);
        if (misfit != null) return refused(misfit.get());
        port.writeOwnedFiles();
        GuestEngine.Answer free = engine("check", bundle.dir.getPath());
        checkCancelled();   // 그만두기가 엔진을 껐으면 답이 없다: 안드로이드가 끈 것과 가린다
        if (free.end() == GuestEngine.End.LOST) return refused(Texts.get(R.string.ext_why_lost));   // 아직 바꾼 것이 없다
        if (free.end() != GuestEngine.End.DONE) return failed(free);
        // 3 묻기
        Log.i(TAG, "확인을 기다림: " + m.id() + " " + m.version() + " " + digest);
        Outcome answer = ask(Consent.request(m, from));
        Log.i(TAG, m.id() + " 확인 → " + answer);
        return answer == Outcome.ALLOWED ? allowed(m, bundle, digest) : refused(switch (answer) {
            case NO_LOCK -> Texts.get(R.string.notice_no_lock_text);
            case EXPIRED -> Texts.get(R.string.ext_why_expired);
            case DENIED -> Texts.get(R.string.ext_why_denied);
            default -> Texts.get(R.string.ext_why_cancelled);
        });
    }

    /** 4 사람이 허용했다: 여기서만 게스트를 바꾼다 */
    private Result allowed(Manifest m, Bundle bundle, String digest) throws IOException, InterruptedException {
        Runnable release = port.awake();
        try {
            GuestEngine.Answer a = engine("install", bundle.dir.getPath(), "--digest", digest);
            if (a.end() != GuestEngine.End.DONE) return failed(a);
            String name = UntrustedText.name(Manifest.localized(m.json().get("name"), Texts.locale().getLanguage()), m.id());
            return new Result(true, Texts.get(R.string.ext_done, name), EngineText.lines(a.json()));
        } finally {
            release.run();
        }
    }

    private static Result refused(String why) { return new Result(false, Texts.get(R.string.ext_failed, why), List.of()); }

    /** 엔진이 안 된다고 했다. 답 없이 꺼졌으면 하다 만 것을 바로 되돌린다 */
    private Result failed(GuestEngine.Answer a) throws IOException, InterruptedException {
        List<String> lines = new ArrayList<>();
        String why;
        switch (a.end()) {
            case BUSY -> why = Texts.get(R.string.ext_why_busy);
            case LOST -> {
                synchronized (this) { why = Texts.get(cancelled ? R.string.ext_why_cancelled : R.string.ext_why_lost); }
                GuestEngine.Answer undone = undo();
                if (undone.end() == GuestEngine.End.DONE) lines.addAll(EngineText.lines(undone.json()));
                else lines.add(Texts.get(R.string.ext_undo_later));
            }
            default -> why = EngineText.reason(a.error());
        }
        if (a.end() == GuestEngine.End.FAILED) lines.add(Texts.get(R.string.ext_undone));
        lines.addAll(EngineText.lines(a.json()));
        return new Result(false, Texts.get(R.string.ext_failed, why), lines);
    }

    // ================= 끊긴 뒤 =================
    /**
     * 지난번에 앱이나 폰이 꺼져 끊긴 일이 있으면 되돌리거나 끝낸다 (규격 5.1 "끊기면 되돌린다"). 없으면 엔진을 부르지 않는다.
     * 돌려주는 값: 사람에게 알릴 줄. 한 일이 없으면 비어 있다
     */
    public List<String> recover() {
        if (!unfinished(port.guestHome()) || !begin()) return List.of();
        Runnable release = port.awake();
        try {
            if (port.otherWork() != null) return List.of();   // 잡은 뒤에 본다 (GuestInstall.start 와 같은 까닭): 앱이 뜰 때 끊긴 우분투 설치도 이어서 돈다
            Files.createDirectories(port.work().toPath());
            GuestEngine.Answer a = undo();
            return a.end() == GuestEngine.End.DONE ? EngineText.lines(a.json()) : List.of();   // 안 됐으면 다음에 다시 해 본다
        } catch (IOException e) {
            Log.w(TAG, "끊긴 확장 일을 되돌리지 못함", e);
            return List.of();
        } catch (InterruptedException e) {
            return List.of();
        } finally {
            release.run();
            end();
        }
    }

    /** 하다 만 설치나 제거의 기록이 있다. 엔진이 모르는 상태는 세지 않는다: 엔진도 건드리지 않아 부를 때마다 그대로다 */
    static boolean unfinished(File guestHome) {
        File[] records = new File(guestHome, RECORDS).listFiles((d, name) -> name.endsWith(".json"));
        if (records == null) return false;
        for (File f : records) {
            try {
                String state = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)).optString("state");
                if (state.equals("installing") || state.equals("removing")) return true;
            } catch (IOException | JSONException e) {
                Log.w(TAG, "확장의 기록을 읽지 못함: " + f.getName(), e);
            }
        }
        return false;
    }

    /** 끊긴 일을 되돌렸다고 알린다 */
    public void recoverAndTell() {
        List<String> lines = recover();
        if (lines.isEmpty()) return;
        Log.i(TAG, "끊긴 일: " + lines);
        notices.post(DeckRequest.act("ext-recovered", Texts.get(R.string.ext_recovered_title), String.join("\n", lines), Texts.get(R.string.page_ok)), a -> { });
    }

    // ================= 디버그 =================
    /**
     * 디버그 인텐트 {@code ext} (docs/DEBUGGING.md): {@code install <게스트 경로의 tar.gz>} | {@code cancel} | {@code list} | {@code recover}.
     * 마켓(#38)이 생기기 전에 실기로 시험하는 길이다. 설치는 여기서도 확인창을 지난다.
     * 명령 코어에 두지 않는 까닭: 거기 두면 저절로 MCP 도구가 된다
     *
     * @param file 게스트 경로 → 폰의 파일
     */
    @NotShown("디버그 인텐트의 답")
    public void debug(String command, Function<String, File> file, Consumer<String> answer) {
        String[] w = command.split("\\s+", 2);
        switch (w[0]) {
            case "cancel" -> answer.accept(cancel() ? "그만두기를 보냄" : "도는 것이 없음");
            case "list", "recover" -> later(() -> raw(w[0]), answer);
            case "install" -> {
                if (w.length < 2) { answer.accept("쓰는 법: install <게스트 경로의 tar.gz>"); return; }
                later(() -> {
                    Result r = install(() -> Files.newInputStream(file.apply(w[1]).toPath()), Origin.FILE);
                    return (r.installed() ? "" : "실패: ") + r.title() + (r.lines().isEmpty() ? "" : " | " + String.join(" | ", r.lines()));
                }, answer);
            }
            default -> answer.accept("모르는 값: " + w[0] + " (install <tar.gz>·cancel·list·recover)");
        }
    }

    private static void later(Supplier<String> work, Consumer<String> answer) { new Thread(() -> answer.accept(work.get()), "deck-extension").start(); }

    /** 엔진의 답 그대로 */
    private String raw(String command) {
        if (!begin()) return Texts.get(R.string.ext_why_busy);
        try {
            Files.createDirectories(port.work().toPath());
            GuestEngine.Answer a = engine.run(out(), p -> { }, command);
            return a.end() + " " + a.json();
        } catch (IOException | InterruptedException e) {
            return FailureText.of(TAG, command, e);
        } finally {
            end();
        }
    }
}
