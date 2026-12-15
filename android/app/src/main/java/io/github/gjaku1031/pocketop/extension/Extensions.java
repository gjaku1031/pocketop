package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.CatalogFailure;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.Fetch;
import io.github.gjaku1031.pocketop.guest.GuestCaller;
import io.github.gjaku1031.pocketop.guest.Trees;
import io.github.gjaku1031.pocketop.mcp.Phone;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;

/**
 * 확장을 깔고, 올리고, 지우는 차례 (규격 5장, ADR-0041·0046). 프로세스에 하나이고 일도 한 번에 하나다.
 * <ol>
 * <li>묶음을 앱의 폴더에 받아 목록의 해시와 견주고 검사한다 ({@link Offer}). 아직 게스트에 풀지 않는다.</li>
 * <li>이 폰에 맞는지({@link Fit}), 함께 깔거나 올릴 것이 무엇인지({@link Dependencies}), 깔린 것과 겹치지 않는지(엔진의 {@code check}) 본다.
 *     여기까지는 바꾼 것이 없다.</li>
 * <li>폰 모달로 묻는다({@link Consent}). 허용은 {@link Notices#allow} 하나라 생체 확인을 지난다.</li>
 * <li>올릴 확장의 프로그램을 내리고, 허용받은 묶음의 해시를 주며 엔진의 {@code install} 을 부른다. 엔진은 설치 폴더에 복사된 것이 그 묶음일 때만 깐다.
 *     끝나면, 됐든 안 됐든, 그때 깔려 있는 판의 프로그램을 다시 띄운다.</li>
 * </ol>
 * 우분투가 바뀐 뒤 깔려 있던 것을 다시 까는 길({@link #again})도 같은 차례다: 모아서 한 번 묻고 하나씩 깐다.
 * 엔진의 {@code install} 을 부르는 자리는 {@link #allowed} 하나다. 묻지 않고 거기 닿는 길도 하나뿐이다: 공식 확장의, 권한이 늘지 않은 업데이트 (결정 19).
 * Claude 가 청한 제거({@link ByAgent})는 {@link #mustAsk(Removal, boolean, boolean)} 가 그렇다고 하면 묻는다. Claude 가 청했고 묻지 않은 일은 Pocketop 알림에 남는다 (ADR-0055).
 * 테마({@link Themes})를 입히고 벗기는 것도 여기의 일이다: 확장을 올리고 지우는 일과 겹치면 안 된다.
 * 폰의 것은 {@link Port} 뒤에 있어 안드로이드 없이 돈다 (단위 시험).
 */
public final class Extensions {
    static final String TAG = "PocketopExtension";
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
        /** 확장이 묶음 밖에서 받는 파일의 길 ({@link Assets}) */
        Assets.Source assets();
        /** 앱과 게스트가 쓸 수 있는 빈자리 (바이트) */
        long free();
        /** 폰이 가진 서명된 공식 목록에 있는 그 확장의 그 판, 그 묶음인가. 망은 쓰지 않는다 */
        boolean listed(String id, String version, String digest);
        /** 폰의 장부와 묶음의 사본을 두는 앱의 폴더 ({@link PhoneRecords}). 게스트에서도 같은 경로로 보여야 한다 */
        File phone();
        /** 게스트 최상단의 폰 쪽 자리 */
        File guestRoot();
        /** 게스트 홈의 폰 쪽 자리 */
        File guestHome();
        /** 우분투를 통째로 다루는 다른 일(우분투 설치, 백업)이 돌고 있으면 그 이름, 아니면 null */
        String otherWork();
        /** 확장이 선언하지 못하는 앱의 파일의 목록을 게스트에 쓴다 (규격 6장) */
        void writeOwnedFiles() throws IOException;
        /** 화면이 꺼져도 하던 일을 마치게 한다. 돌려준 것을 부르면 놓는다 */
        Runnable awake();
        /** 그 확장들의 저절로 도는 프로그램을 내린다. 다 내려가면 돌아온다. 돌려준 것을 부르면 그때 깔려 있는 대로 다시 띄운다 ({@link Services#hold}) */
        Runnable hold(Collection<String> ids);
        /** 그 가운데 사람이 타일이나 위젯으로 연 프로그램이 돌고 있는 확장: 올리거나 지우면 닫힌다 (결정 71) */
        List<String> open(Collection<String> ids);
        /** 저절로 도는 프로그램이 거듭 죽어 멈춘 '고장' 인가 ({@link Services#broken}) */
        boolean broken(String id);
        /** 앱에 실려 나오는 그 기능의 확장이 깔려 있나 ({@link AppFeatures#installed}) */
        boolean carried(AppFeatures.Feature f);
        /** 그 기능이 폰에 둔 데이터를 지운다 ({@link AppFeatures#usersErased}) */
        void erase(AppFeatures.Feature f);
        /** 그 확장들을 지웠다: 그 타일에 사람이 둔 아이콘 이미지를 지운다 (사용자 12-15) */
        void removed(List<String> ids);
        /** 테마가 바꾸는 폰 화면의 것 */
        Themes.Phone pocketop();
        /** 마켓의 목록. fresh 면 새로 받아 보고, 못 받으면 마지막으로 받은 것이다. 한 번도 받지 못했으면 빈 것 */
        Catalog.View catalog(boolean fresh);
    }

    /** 의존을 찾는 길. 운영은 {@link CatalogOffers} */
    interface Source {
        /** {@link Dependencies.Finder#find} 와 같은 약속. 없으면 null */
        Offer find(String id, Origin from) throws IOException;
    }

    /**
     * 제거하기 전에 사람에게 물을 것 (규격 5.3 의 1).
     *
     * @param dependents 이것이 꼭 있어야 해서 함께 지워야 하는 확장
     * @param orphans    의존으로 따라왔고 이제 아무도 기대지 않아 함께 지워질 확장
     * @param changed    설치 뒤에 바뀐, 되돌릴지 물어야 하는 파일. 그 테마를 입고 있으면 입힌 뒤에 바뀐 것도 ({@link Themes#changed})
     * @param data       '같이 지우기' 를 고르면 지워질 자리와, 앱 기능의 데이터
     * @param open       사람이 연 프로그램이 돌고 있어 그것이 닫힐 확장
     */
    public record Removal(String id, List<String> dependents, List<String> orphans, List<String> changed, List<String> data, List<String> open) {
        /** 제거로 함께 지워질 것 모두 */
        List<String> all() {
            List<String> out = new ArrayList<>(List.of(id));
            out.addAll(dependents);
            out.addAll(orphans);
            return out;
        }
    }

    /** 일의 끝. title 은 한 줄(됐는지, 안 됐으면 까닭), lines 는 더 알릴 것(선언 밖에 쓴 파일, 남긴 파일, 되돌렸다는 말) */
    public record Result(boolean done, String title, List<String> lines) { }

    /** 하는 일이 어디까지 왔나. 기다리는 화면에 보일 것 */
    public enum Stage {
        /** 묶음을 받아 살펴본다. 바꾼 것이 없다 */
        GETTING,
        /** 폰 모달에서 허용을 기다린다 */
        ASKING,
        /** 우분투를 바꾼다 */
        WORKING
    }

    /** 사람이 화면에서 누른 것이 아니라 Claude 가 청한 일 하나 (ADR-0055) */
    static final class ByAgent {
        /** 확인창을 띄울 때 부른다. 돌려준 것은 답이 온 뒤에 */
        private final Supplier<Runnable> asking;
        /** 청한 쪽이 그만뒀다. Extensions 의 잠금 */
        private boolean stopped;

        ByAgent(Supplier<Runnable> asking) { this.asking = asking; }
    }

    /** 지금 하는 일의 글 */
    private enum Work {
        INSTALL(R.string.ext_done, R.string.ext_failed), UPDATE(R.string.ext_updated, R.string.ext_update_failed),
        /** 고장난 확장을 깔려 있는 그 묶음으로 다시 (규격 5.5), 또는 태그 없는 저장소의 새 끝 커밋으로. 엔진에는 같은 판으로의 업데이트다 */
        AGAIN(R.string.ext_again_done, R.string.ext_again_failed),
        REMOVE(R.string.ext_removed, R.string.ext_remove_failed),
        /** 우분투가 바뀐 뒤 여럿을 다시 (규격 5.4). 하나하나는 INSTALL 이나 AGAIN 이 된다 */
        BACK(R.string.ext_back_done, R.string.ext_again_failed),
        THEME_ON(R.string.theme_done, R.string.theme_failed), THEME_OFF(R.string.theme_off_done, R.string.theme_off_failed);

        @StringRes final int done, failed;
        Work(@StringRes int done, @StringRes int failed) { this.done = done; this.failed = failed; }
    }

    /** 풀고 검사를 마친 묶음 하나. 이 뒤에 바뀐 파일은 엔진이 digest 와 견주어 알아챈다. manifest 는 그 해시에 든 바이트에서, 출처는 그 해시를 목록과 견주어 나온 것이다 */
    private record Ready(Dependencies.Candidate candidate, Bundle bundle, String digest) { }

    private final Port port;
    private final Notices notices;
    private final GuestEngine engine;
    private final PhoneRecords phone;
    private final Themes themes;
    private final WidgetPresets presets;
    /** 아래 넷은 this 잠금 */
    private boolean busy, cancelled;
    /** 확인창의 답을 기다리는 스레드 */
    private Thread asking;
    /** 그만두기가 멈출 수 있는 엔진 */
    private Process process;
    private volatile Stage stage;
    private volatile Runnable onStage = () -> { };
    /** 아래 둘은 일하는 스레드만 */
    private Work work;
    /** 이번 일을 청한 것이 Claude 면 그 일, 사람이면 null. 쓰는 것은 일하는 스레드, 읽는 것은 잠금 안에서도 */
    private ByAgent by;
    /** 이번에 까는 확장이 이어받아 지울 깔린 옛 확장 (목록의 replaces, #216). 일하는 스레드만 */
    private List<Records.Entry> adopting = List.of();
    /** 이번 일을 시작하며 정리한, 전에 끊긴 일의 알림 */
    private List<String> before = List.of();

    public Extensions(Port port, Notices notices) {
        this.port = port;
        this.notices = notices;
        this.engine = new GuestEngine(port);
        this.phone = new PhoneRecords(port.phone());
        this.themes = new Themes(port.pocketop(), new Desktop(), new Themes.Installed() {
            @Override public List<Theme> themes() { return Theme.of(declared(), port.guestRoot()); }
            @Override public List<Widget> widgets() { return placeable(declared()); }
        });
        this.presets = new WidgetPresets(port.pocketop());
    }

    /** 놓을 수 있는 위젯 모두 (앱의 것도) */
    private static List<Widget> placeable(List<Declared.Item> declared) {
        List<Widget> out = BuiltinWidgets.own();
        out.addAll(DeclaredWidgets.of(declared));
        return out;
    }

    // ================= 한 번에 하나 =================
    private boolean begin() { return begin(null); }

    private synchronized boolean begin(ByAgent agent) {
        if (busy) return false;
        busy = true;
        by = agent;
        cancelled = agent != null && agent.stopped;
        return true;
    }

    private void end() {
        clean();
        synchronized (this) { busy = false; by = null; }
        at(null);
    }

    /** 하는 일이 어디까지 왔나. 일이 없거나, 끊긴 일을 정리하는 것처럼 사람이 시키지 않은 일이면 null */
    public Stage stage() { return stage; }

    /** {@link #stage} 가 바뀔 때와 일이 끝날 때마다 부를 것 (일하는 스레드에서). 하나만 둔다: 마켓이 쓴다 */
    public void onStage(Runnable r) { onStage = r; }

    private void at(Stage s) {
        stage = s;
        onStage.run();
    }

    private void clean() {
        try { Trees.removeTree(port.work()); } catch (IOException e) { Log.w(TAG, "풀어 둔 묶음을 지우지 못함", e); }
    }

    /** 확장을 깔거나 지우거나 되돌리고 있다 (확인창을 열어 둔 때도). 종료 타일과 우분투 설치가 기다린다 */
    public synchronized boolean busy() { return busy; }

    /**
     * 하던 설치나 업데이트를 그만둔다. 확인창이 떠 있으면 거두고, 엔진이 돌고 있으면 깔기 전으로 되돌리게 한다.
     * 다 깔린 뒤에 온 것은 늦은 것이라 설치는 된 것으로 끝나고, 되돌리기와 제거는 그만둘 수 없다 (규격 5.1). 도는 것이 없으면 false
     */
    public synchronized boolean cancel() {
        if (!busy) return false;
        cancelled = true;
        if (process != null) process.destroy();
        if (asking != null) asking.interrupt();
        return true;
    }

    /** 청한 쪽이 그만뒀다. 그 일이 아직 시작하지 않았으면 시작하자마자 그만두고, 남의 일이 돌고 있으면 건드리지 않는다 */
    synchronized void cancel(ByAgent agent) {
        agent.stopped = true;
        if (by == agent) cancel();
    }

    private synchronized boolean cancelled() { return cancelled; }

    private synchronized void checkCancelled() throws InterruptedException { if (cancelled) throw new InterruptedException("그만둠"); }

    /** 묻고 답을 기다린다 */
    private Notices.Answer ask(PocketopRequest r) throws InterruptedException {
        synchronized (this) {
            checkCancelled();
            asking = Thread.currentThread();
        }
        at(Stage.ASKING);
        Runnable answered = () -> { };
        try {
            if (by != null) answered = by.asking.get();
            return notices.ask(r, WAIT_MS);
        } finally {
            answered.run();
            synchronized (this) {
                asking = null;
                Thread.interrupted();   // 답과 같은 때에 온 그만두기: cancelled 로 남아 있다
            }
        }
    }

    /** 허용이 아닌 답의 까닭 */
    private static String why(Outcome answer) {
        return switch (answer) {
            case NO_LOCK -> Texts.get(R.string.notice_no_lock_text);
            case EXPIRED -> Texts.get(R.string.ext_why_expired);
            case DENIED -> Texts.get(R.string.ext_why_denied);
            default -> Texts.get(R.string.ext_why_cancelled);
        };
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

    /** 그만둘 수 없는 엔진 일: 되돌리기와 제거 */
    private GuestEngine.Answer steady(String... args) throws IOException, InterruptedException { return engine.run(out(), p -> { }, args); }

    private File out() { return new File(port.work(), "engine.out"); }

    private interface Task { Result run() throws IOException, InterruptedException; }

    /** 일 하나의 처음과 끝. 여기서 새는 예외는 모두 글이 된다 */
    private Result one(Work what, ByAgent agent, Task task) {
        if (!begin(agent)) return new Result(false, Texts.get(what.failed, Texts.get(R.string.ext_why_busy)), List.of());
        Runnable release = port.awake();   // 받는 동안과 답을 기다리는 동안도: 화면이 꺼지면 받기가 끊기고, 기다림의 끝도 오지 않는다
        work = what;
        before = List.of();
        try {
            at(Stage.GETTING);
            String other = port.otherWork();
            if (other != null) return refused(Texts.get(R.string.ext_why_other_work, other));
            clean();   // 지난번에 앱이 꺼지며 남은 것
            Files.createDirectories(port.work().toPath());
            before = settle();   // 깔린 것이 확실해야 무엇을 함께 깔고 지울지 정한다
            try {
                return task.run();
            } finally {
                followed();
            }
        } catch (BadManifestException e) {
            Log.w(TAG, "묶음이 규격에 맞지 않음", e);
            return refused(Fit.BROKEN.get());
        } catch (InterruptedException e) {
            return refused(Texts.get(R.string.ext_why_cancelled));
        } catch (IOException e) {
            Log.w(TAG, "확장 일 실패", e);
            return refused(FailureText.text(e));
        } finally {
            release.run();
            end();
        }
    }

    private Result refused(String why) { return new Result(false, Texts.get(work.failed, why), before); }

    // ================= 설치와 업데이트 =================
    /**
     * 목록에서 고른 것을 받아 묻고 깐다. 같은 id 의 낮은 판이 깔려 있으면 올리고, 깔려 있는 그 묶음이 고장나 있으면 다시 깐다.
     * 다 끝날 때까지 돌아오지 않는다: 메인 스레드에서 부르지 않는다
     *
     * @param optional 권하는 의존 가운데 사람이 함께 고른 것의 id
     */
    public Result install(CatalogOffers choice, Set<String> optional) { return install(null, choice, optional); }

    /**
     * 고장난 것을 깔 때 폰에 남긴 묶음으로 다시 깐다 (규격 5.5). 묻고 까는 길은 {@link #install} 과 같다.
     * 목록에 없어 받을 곳이 없는 것(파일로 넣은 것, 주소로 더했던 것)의 길이다.
     * 공식 목록이 내렸는지 시작할 때와 허용받은 뒤에 본다: 줄을 서거나 답을 기다리는 사이에 내려갈 수 있다
     */
    Result reinstall(String id) {
        return one(Work.INSTALL, null, () -> {
            PhoneRecords.Entry e = phone.read().get(id);
            if (e == null || e.digest().isEmpty()) return refused(Texts.get(R.string.ext_back_no_bundle));
            return run(Offer.kept(phone.bundle(e.digest()), e, () -> withdrawn(port.catalog(false), e)), Set.of(), (other, from) -> null);
        });
    }

    /** 공식 목록이 그 확장을 내렸으면 내린 까닭. 아니면 null */
    private static String withdrawn(Catalog.View list, PhoneRecords.Entry e) { return Market.withdrawn(list, e.id(), e.version(), e.origin()); }

    /** {@link #install(CatalogOffers, Set)}  과 같되 Claude 가 청한 것 */
    Result install(ByAgent agent, CatalogOffers choice, Set<String> optional) { return install(agent, choice.root(), optional, choice); }

    Result install(Offer offer, Set<String> optional, Source source) { return install(null, offer, optional, source); }

    /**
     * 사람이 파일 창에서 고른 꾸러미를 깔거나 올린다 (이 저장소 #171). 확인 안 된 것이라 늘 묻는다. 화면만 부른다: 명령 코어에 두면 저절로 MCP 도구가 된다
     *
     * @param official 공식 목록이 쓰는 id 인가
     */
    Result installFile(Offer.Archive picked, Predicate<String> official, Source source) {
        return one(Work.INSTALL, null, () -> {
            File copy;
            try { copy = PickedFile.take(picked, port.work(), new ManifestReader(port.schema()), official, this::cancelled); }
            catch (BundleArchive.Stopped e) { throw new InterruptedException("그만둠"); }
            return run(Offer.file(() -> Files.newInputStream(copy.toPath())), Set.of(), source);
        });
    }

    /**
     * 우분투의 Claude 가 만든 확장 폴더를 깔거나 올린다 (ADR-0064). 폴더는 한 번만 읽어 앱의 폴더에 떠 두고 검사와 확인창과 설치가 모두 그 사본을 본다:
     * 묻는 사이에 원본을 고쳐도 보인 것과 깔리는 것이 같다. 규격에 맞지 않으면 묻지 않고, 틀린 곳을 모두 답한다
     *
     * @param folder 그 폴더를 묶은 tar (압축하지 않은 것)
     */
    Result installMade(ByAgent agent, Offer.Archive folder, Source source) {
        return one(Work.INSTALL, agent, () -> {
            File copy = new File(port.work(), "made.tar.gz");
            try (InputStream in = folder.open(); OutputStream out = new GZIPOutputStream(Files.newOutputStream(copy.toPath()))) {
                PickedFile.copy(in, out, this::cancelled);
            } catch (BundleArchive.Stopped e) { throw new InterruptedException("그만둠"); }
            try {
                return run(Offer.made(() -> Files.newInputStream(copy.toPath())), Set.of(), source);
            } catch (BadManifestException e) {
                Log.i(TAG, "만든 확장이 규격에 맞지 않음: " + e.getMessage());
                List<String> lines = new ArrayList<>(before);
                e.problems.stream().limit(MAX_PROBLEMS).map(Problem::toString).forEach(lines::add);
                if (e.problems.size() > MAX_PROBLEMS) lines.add(Texts.get(R.string.ext_made_more, e.problems.size() - MAX_PROBLEMS));
                return new Result(false, Texts.get(work.failed, Texts.get(R.string.ext_made_broken)), lines);
            }
        });
    }

    /** 한 번에 답하는 틀린 곳 */
    private static final int MAX_PROBLEMS = 20;

    private Result install(ByAgent agent, Offer offer, Set<String> optional, Source source) { return one(Work.INSTALL, agent, () -> run(offer, optional, source)); }

    private Result run(Offer offer, Set<String> optional, Source source) throws IOException, InterruptedException {
        checkCancelled();
        adopting = List.of();
        boolean bare = bare();
        // 우분투가 있으면 게스트의 것만 본다: 폰에만 있는 의존은 이번에 게스트에도 깐다
        Map<String, Records.Entry> installed = bare ? installed() : Records.read(port.guestHome());
        Map<String, Ready> ready = new HashMap<>();
        Ready root = ready(offer, 0);
        String id = root.candidate.id();
        ready.put(id, root);
        Records.Entry old = installed.get(id);
        if (old != null) {
            work = Work.UPDATE;
            int c = Versions.compare(root.candidate.version(), old.version());
            boolean same = root.digest.equals(old.digest());
            if (c == 0 && (port.broken(id) || lost(id) || !same && offer.untagged())) {
                work = Work.AGAIN;
                // 같은 판 번호로 내용만 바꾼 것은 받지 않는다. 태그 없는 저장소를 사람이 주소로 다시 더한 때만 다르다 (규격 2장)
                if (!same && !offer.untagged()) return refused(Texts.get(made(root) ? R.string.ext_made_version : R.string.ext_why_other_bundle, old.version()));
            } else if (c == 0 && !same && made(root)) {
                return refused(Texts.get(R.string.ext_made_version, old.version()));
            } else if (c <= 0) return refused(Texts.get(c == 0 ? R.string.ext_why_installed : R.string.ext_why_older, old.version()));
        }
        adopting = old == null && !bare ? adoptable(root, installed) : List.of();
        List<Ready> all = Dependencies.resolve(root.candidate, optional, installed, (other, from) -> {
            checkCancelled();
            Offer found = source.find(other, from);
            if (found == null) return null;
            try {
                Ready r = ready(found, ready.size());
                ready.put(r.candidate.id(), r);
                return r.candidate;
            } catch (BadManifestException e) {
                Log.w(TAG, other + " 의 묶음이 규격에 맞지 않음", e);
                throw new ShownFailure(Texts.get(R.string.ext_dep_misfit, other, Fit.BROKEN.get()), e);
            } catch (CatalogFailure e) {
                throw new ShownFailure(Texts.get(R.string.ext_dep_misfit, other, FailureText.text(e)), e);
            } catch (Misfit e) {
                throw new ShownFailure(Texts.get(R.string.ext_dep_misfit, other, e.why.get()), e);
            }
        }).stream().map(c -> ready.get(c.id())).collect(Collectors.toList());
        if (!bare) {
            // 기록만 남고 우분투와 함께 없어진 의존: 깔린 것으로 치면 없는 것 위에 깐다
            for (Ready r : all) for (Depend d : Depend.of(r.candidate.manifest())) {
                Records.Entry needed = installed.get(d.id());
                if (!d.optional() && needed != null && !ready.containsKey(d.id()) && !placed(needed)) return refused(Texts.get(R.string.ext_back_needs, d.id()));
            }
            port.writeOwnedFiles();
            GuestEngine.Answer free = engine(Stream.concat(Stream.of("check"), all.stream().flatMap(r -> Stream.of(Stream.of(r.bundle.dir.getPath()), again(r, root), adopt(r, root)).flatMap(x -> x))).toArray(String[]::new));
            checkCancelled();   // 그만두기가 엔진을 껐으면 답이 없다: 안드로이드가 끈 것과 가린다
            if (free.end() == GuestEngine.End.LOST) return refused(Texts.get(R.string.ext_why_lost));   // 아직 바꾼 것이 없다
            if (free.end() != GuestEngine.End.DONE) return failed(free, id);
        }
        Assets.needRoom(all.stream().mapToLong(r -> Assets.room(r.candidate.manifest())).sum(), port.free());   // 허용받고 나서 자리가 없다고 하지 않는다
        boolean others = by != null && all.size() > 1;   // Claude 는 확장 하나를 말했는데 다른 것까지 멈추고 바뀐다
        boolean consent = others || !adopting.isEmpty() || all.stream().anyMatch(r -> mustAsk(r, installed.get(r.candidate.id())));
        List<String> open = port.open(all.stream().map(r -> r.candidate.id()).collect(Collectors.toList()))
                .stream().map(o -> Consent.name(ready.get(o).candidate.manifest())).collect(Collectors.toList());
        if (!consent && open.isEmpty() && !made(root)) {
            Log.i(TAG, "권한이 늘지 않은 공식 업데이트라 묻지 않음: " + id + " " + root.candidate.version());
            return tell(allowed(root, all, old, false));
        }
        Log.i(TAG, "확인을 기다림: " + id + " " + root.candidate.version() + " " + root.digest + (all.size() > 1 ? " 외 " + (all.size() - 1) : "") + (open.isEmpty() ? "" : ", 닫히는 프로그램 있음"));
        // 허용받을 것이 없으면 닫힌다는 것만 묻는다: 이미 허용한 목록을 생체 확인까지 다시 시키지 않는다
        Outcome answer = ask(!consent ? made(root) ? Consent.changed(item(root, installed), Bundle.kept(phone.bundle(phone.read().get(id).digest())), root.bundle, open) : Consent.closing(item(root, installed), open, by != null)
                : Consent.request(item(root, installed), all.stream().filter(r -> r != root).map(r -> item(r, installed)).collect(Collectors.toList()), open, by != null, adoptedNames())).outcome();
        Log.i(TAG, id + " 확인 → " + answer);
        if (answer != Outcome.ALLOWED) return refused(why(answer));
        offer.mustStand();
        return allowed(root, all, old, false);
    }

    private static boolean made(Ready r) { return r.candidate.origin().kind() == Origin.Kind.MADE; }

    /** 묶음은 멀쩡하지만 이 폰에 안 맞음 */
    private static final class Misfit extends ShownFailure {
        final ShownText why;
        Misfit(ShownText why) { super(why.get()); this.why = why; }
    }

    /** 묶음 하나를 받아 검사한다. 목록의 것은 해시가 맞은 뒤에만 읽는다 */
    private Ready ready(Offer offer, int n) throws IOException, InterruptedException {
        File into = new File(port.work(), "bundle-" + n);
        Files.createDirectories(into.toPath());
        Offer.Received got;
        try { got = offer.receive(into, this::cancelled); } catch (BundleArchive.Stopped e) { throw new InterruptedException("그만둠"); }
        checkCancelled();
        return ready(got, offer::confirm);
    }

    /** 받으려던 그 확장인지 보는 것. 아니면 던진다 */
    private interface Expected { void confirm(ManifestReader.Head head) throws IOException; }

    private Ready ready(Offer.Received got, Expected expected) throws IOException {
        Bundle bundle = got.bundle();
        ManifestReader reader = new ManifestReader(port.schema());
        Object json = StrictJson.parse(bundle.manifest());
        ManifestReader.Head head = reader.head(json);
        expected.confirm(head);
        Fit.Device device = port.device();
        if (!Fit.readable(device.appVersion())) Log.w(TAG, "앱의 판 " + device.appVersion() + " 을 읽을 수 없어 minAppVersion " + head.minAppVersion() + " 을 보지 않음");
        ShownText misfit = Fit.head(head, device);
        if (misfit != null) throw new Misfit(misfit);
        Manifest m = reader.full(json);
        List<Problem> problems = bundle.check(m, port.images());
        // Claude 가 chmod 를 빠뜨린 채 깔리면 사람이 허용한 뒤에야 눌러도 안 되는 타일로 드러난다
        if (got.origin() == Origin.MADE) problems.addAll(bundle.notExecutable());
        if (!problems.isEmpty()) throw new BadManifestException(problems);
        // 여기로 깔면 '깔림' 이 앱 설정과 게스트에 두 벌이 된다 (ADR-0054). 다른 확장의 의존으로 와도 마찬가지다
        if (AppFeatures.carried(m, got.origin()) != null) throw new Misfit(ShownText.of(R.string.ext_fit_carried));
        misfit = Fit.rest(m, got.origin(), device);
        if (misfit != null) throw new Misfit(misfit);
        return new Ready(new Dependencies.Candidate(m, got.origin()), bundle, got.digest());
    }

    private Consent.Item item(Ready r, Map<String, Records.Entry> installed) {
        Records.Entry old = installed.get(r.candidate.id());
        return new Consent.Item(r.candidate.manifest(), r.candidate.origin(), old == null ? null : old.version(), port.device().debug());
    }

    /**
     * 확인창에 모두 보이고 본인 확인까지 받아야 하나: 새로 까는 것, 확인 안 된 것(결정 72), 권한이 늘어난 것. 옛 판의 권한은 깔 때 남겨 둔 묶음에서 읽고, 알 수 없으면 늘어난 것이다.
     * 우분투가 바뀐 뒤 아직 다시 깔지 않은 것도 그렇다: 남겨 둔 묶음이 백업에서 왔을 수 있다.
     * Claude 가 고쳐 올린 제 확장은 권한이 그대로면 아니다. 그때도 {@link Consent#changed} 로 묻는다 (ADR-0064)
     */
    private boolean mustAsk(Ready r, Records.Entry old) {
        if (old == null || r.candidate.origin().kind() != Origin.Kind.OFFICIAL && !(made(r) && by != null && work == Work.UPDATE)) return true;
        PhoneRecords.Entry kept = phone.read().get(old.id());
        if (kept == null || kept.due() || kept.broken()) return true;
        // 게스트의 기록은 게스트가 고칠 수 있다: 파일에서 깐 것을 만든 것으로 적어 가볍게 묻게 하지 못한다
        if (made(r) && !kept.origin().equals(Origin.MADE.text())) return true;
        try {
            Manifest was = allowed(kept), now = r.candidate.manifest();
            // 받을 파일은 권한이 아니지만, 만든 것의 새 판을 묻는 창에는 그 주소가 보이지 않는다
            return Consent.grown(was, now) || made(r) && !was.items("assets").equals(now.items("assets"));
        } catch (IOException e) {
            Log.w(TAG, old.id() + " 의 남겨 둔 묶음을 읽지 못해 다시 물음", e);
            return true;
        }
    }

    /**
     * 공식 목록이 이 확장으로 잇는다고 적은(replaces) 깔린 확장들 (#216, 규격 3.1 "id"). 엔진이 그 파일과 설정·상태 폴더를 넘겨받고 그것들을 지운다.
     * 목록의 그 묶음을 받은 때만: 목록 밖 확장은 남의 확장을 이어받는다고 할 수 없다
     */
    private List<Records.Entry> adoptable(Ready root, Map<String, Records.Entry> installed) {
        if (root.candidate.origin().kind() != Origin.Kind.OFFICIAL) return List.of();
        ExtensionEntry e = port.catalog(false).official().stream().filter(x -> x.id.equals(root.candidate.id()) && x.sha256.equals(root.digest)).findFirst().orElse(null);
        if (e == null) return List.of();
        return installed.values().stream().filter(r -> r.installed() && e.takesOver(r.id(), Repository.of(r.origin())))
                .sorted(java.util.Comparator.comparing(Records.Entry::id)).collect(Collectors.toList());
    }

    /** 엔진에 주는, 이어받을 깔린 확장. 사람이 고른 확장에만 한다 */
    private Stream<String> adopt(Ready r, Ready root) { return r == root ? adopting.stream().flatMap(a -> Stream.of("--adopt", a.id())) : Stream.empty(); }

    private List<String> adoptedIds() { return adopting.stream().map(Records.Entry::id).collect(Collectors.toList()); }

    /** 확인창과 결과에 보일 이어받는 확장의 이름. 깔 때 남긴 묶음에서 읽고, 못 읽으면 id */
    private List<String> adoptedNames() {
        Map<String, PhoneRecords.Entry> kept = phone.read();
        List<String> out = new ArrayList<>();
        for (Records.Entry a : adopting) {
            String name = a.id();
            try {
                if (kept.get(a.id()) != null) name = Consent.name(allowed(kept.get(a.id())));
            } catch (IOException e) {
                Log.i(TAG, a.id() + " 의 남겨 둔 묶음을 읽지 못해 id 로 보임");
            }
            out.add(name);
        }
        return out;
    }

    /**
     * 이어받았다: 옛것의 위젯 묶음과 입은 테마를 이 확장의 것으로 하고, 폰의 장부에서 옛것을 뺀다. 엔진은 이미 옛것의 기록을 넘기고 지웠다.
     * 위젯 배치는 그대로다: 묶음을 되돌리지도 이 확장의 것을 또 앞세우지도 않는다
     */
    private void took(Ready root) throws IOException {
        if (adopting.isEmpty()) return;
        List<String> ids = adoptedIds();
        presets.handOver(ids, root.candidate.id());
        themes.handOver(ids, root.candidate.id());
        gone(ids, List.of());
        Log.i(TAG, root.candidate.id() + " 가 이어받음: " + ids);
    }

    /** 엔진에 주는, 깔려 있는 것과 같은 판이어도 된다는 말. 사람이 고른 확장에만 한다 */
    private Stream<String> again(Ready r, Ready root) { return r == root && work == Work.AGAIN ? Stream.of("--again") : Stream.empty(); }

    /** 사람이 허용했다: 여기서만 게스트를 바꾼다. all 은 의존이 먼저다. old 는 고른 확장의 하기 전 기록, 새로 깔면 null. auto 면 root 도 의존으로 따라왔던 것이다 */
    private Result allowed(Ready root, List<Ready> all, Records.Entry old, boolean auto) throws IOException, InterruptedException {
        String id = root.candidate.id();
        Map<String, File> assets = assets(all);
        if (bare()) return shelve(root, all, assets);
        List<String> args = new ArrayList<>(List.of("install"));
        for (Ready r : all) {
            args.addAll(List.of(r.bundle.dir.getPath(), "--digest", r.digest, "--origin", r.candidate.origin().text()));
            if (assets.containsKey(r.candidate.id())) args.addAll(List.of("--assets", assets.get(r.candidate.id()).getPath()));
            if (r != root || auto) args.add("--auto");   // 이미 깔린 것을 올릴 때는 엔진이 전의 표시를 지킨다
            again(r, root).forEach(args::add);
            adopt(r, root).forEach(args::add);
        }
        at(Stage.WORKING);
        List<String> ids = all.stream().map(r -> r.candidate.id()).collect(Collectors.toList());
        List<String> held = Stream.concat(ids.stream(), adoptedIds().stream()).collect(Collectors.toList());   // 이어받을 것의 프로그램도 내리고 테마도 벗겨 둔다
        for (Ready r : all) {
            phone.came(r.candidate.id(), r.digest, r.candidate.origin());   // 적지 못하면 깔지 않는다: 깐 뒤에는 공식인지 알 수 없다
            try { phone.keep(r.digest, r.bundle.dir); } catch (IOException e) { Log.w(TAG, r.candidate.id() + " 의 묶음을 남겨 두지 못함: 우분투가 바뀌면 다시 받아야 한다", e); }
        }
        List<String> names = adopting.isEmpty() ? List.of() : adoptedNames();
        return around(held, false, () -> {
            GuestEngine.Answer a = engine(args.toArray(new String[0]));
            if (a.end() != GuestEngine.End.DONE) {
                Result r = failed(a, id);
                Records.Entry now = Records.read(port.guestHome()).get(id);
                // 다 놓인 뒤에 꺼진 것은 recover 가 앞으로 끝냈다: 된 일을 안 됐다고 하지 않는다. 다시 깐 것은 판이 같아서 설치 폴더로 가린다
                if (a.end() != GuestEngine.End.LOST || now == null || !now.installed() || !now.version().equals(root.candidate.version()) || old != null && now.dir().equals(old.dir())) return r;
                phone.settled(ids, false);
                took(root);
                return new Result(true, Texts.get(work.done, Consent.name(root.candidate.manifest())), r.lines);
            }
            phone.settled(ids, false);
            took(root);
            for (Ready r : all) phone.dropAssets(r.digest);
            List<String> lines = new ArrayList<>(before);
            with(root, all, lines);
            if (!names.isEmpty()) lines.add(Texts.get(R.string.ext_adopted, String.join(", ", names)));
            lines.addAll(EngineText.lines(a.json()));
            return new Result(true, Texts.get(work.done, Consent.name(root.candidate.manifest())), lines);
        });
    }

    /** 자산을 받지 못했다: 아직 아무것도 바꾸지 않았다 */
    private static final class NotReceived extends IOException {
        NotReceived(IOException e) { super(null, e); }   // 글은 까닭의 것
    }

    /**
     * 허용받은 것들의 자산을 앱의 폴더에 받는다 (규격 3.10): 확장 id → 폴더.
     * 아직 바꾼 것이 없어 안 되면 던지기만 하면 된다: 받던 것은 일이 끝날 때 지워진다
     */
    private Map<String, File> assets(List<Ready> all) throws IOException, InterruptedException {
        Map<String, File> out = new HashMap<>();
        Map<String, Records.Entry> installed = installed();
        for (Ready r : all) {
            Manifest m = r.candidate.manifest();
            if (!Assets.any(m)) continue;
            at(Stage.GETTING);
            List<File> have = new ArrayList<>(List.of(phone.assets(r.digest)));
            Records.Entry old = installed.get(m.id());
            if (old != null) have.add(new File(old.folder(port.guestRoot()), ManifestRules.ASSETS));
            File into = new File(port.work(), "assets-" + m.id());
            try {
                Assets.needRoom(Assets.room(m), port.free());
                Assets.receive(m, into, new File(port.work(), "asset"), have, port.assets(), this::cancelled);
                checkCancelled();
                List<Problem> problems = r.bundle.check(m, into, port.images());
                if (!problems.isEmpty()) throw new ShownFailure(Fit.BROKEN.get(), new BadManifestException(problems));
            } catch (Fetch.Cancelled | BundleArchive.Stopped e) {
                throw new InterruptedException("그만둠");
            } catch (IOException e) {
                throw new NotReceived(e);
            }
            out.put(m.id(), into);
        }
        return out;
    }

    private static void with(Ready root, List<Ready> all, List<String> lines) {
        if (all.size() > 1) lines.add(Texts.get(R.string.ext_with_installed, String.join(", ", all.stream().filter(r -> r != root).map(r -> r.candidate.id()).collect(Collectors.toList()))));
    }

    /** 우분투가 없다: {@code needs.ubuntu} 가 none 인 확장만 깔 수 있고 ({@link Fit}), 깔린 것은 폰에 둔 묶음이다 */
    private boolean bare() { return port.device().ubuntu() == Fit.Ubuntu.NONE; }

    /**
     * 우분투 없는 폰에 깐다 (규격 3.2 의 none, ADR-0051): 허용받은 묶음을 폰에 두고 장부에 적는 것이 전부다. 도는 것이 없어 실패할 것도 되돌릴 것도 없다.
     * 우분투가 생기면 {@link #again} 이 묻고 그리로 옮긴다
     */
    private Result shelve(Ready root, List<Ready> all, Map<String, File> assets) throws IOException, InterruptedException {
        Map<String, Records.Entry> was = installed();
        List<String> ids = all.stream().map(r -> r.candidate.id()).collect(Collectors.toList());
        return around(ids, false, () -> {
            List<PhoneRecords.Entry> added = new ArrayList<>();
            for (Ready r : all) {
                Manifest m = r.candidate.manifest();
                Records.Entry old = was.get(m.id());
                File got = assets.get(m.id());
                phone.came(m.id(), r.digest, r.candidate.origin());
                phone.keep(r.digest, r.bundle.dir, got == null ? null : to -> Assets.place(m, got, to));
                if (!Bundle.kept(phone.bundle(r.digest)).digest().equals(r.digest)) return refused(Texts.get(R.string.ext_why_changed));   // 엔진이 하는 확인과 같다 (ADR-0041 결정 5)
                added.add(new PhoneRecords.Entry(m.id(), m.version(), r.candidate.origin().text(), r.digest, old == null ? r != root : old.auto(), m.ubuntu(), false, false));
            }
            phone.place(added);
            List<String> lines = new ArrayList<>(before);
            with(root, all, lines);
            return new Result(true, Texts.get(work.done, Consent.name(root.candidate.manifest())), lines);
        });
    }

    /** 그 확장들의 프로그램을 내리고 입힌 테마를 벗겨 둔 채로 엔진의 일을 한다. 끝나면, 됐든 안 됐든, 그때 깔려 있는 판의 것으로 되돌린다 */
    private Result around(Collection<String> ids, boolean keepChanged, Task task) throws IOException, InterruptedException {
        at(Stage.WORKING);
        Runnable up = port.hold(ids);
        Set<String> had = settled();
        try {
            Themes.Held theme = themes.hold(ids, keepChanged);
            List<String> lines = new ArrayList<>();
            Result r;
            try {
                r = task.run();
            } finally {
                try { lines.addAll(theme.release()); } catch (IOException e) { Log.w(TAG, "벗겨 둔 테마를 되돌리지 못함. 다음에 다시 한다", e); }
                lines.addAll(layout(had));
            }
            lines.addAll(0, r.lines);
            return new Result(r.done, r.title, lines);
        } finally {
            followed();
            up.run();
        }
    }

    /** 깔려 있는 것. 처음 까는 중에 끊긴 것은 아직 아니다 */
    private Set<String> settled() { return installed().values().stream().filter(e -> !e.state().equals("installing")).map(Records.Entry::id).collect(Collectors.toSet()); }

    /** 확장이 바뀐 뒤의 위젯 배치 ({@link WidgetPresets}). 안 되더라도 확장의 일은 된 것이다 */
    private List<String> layout(Set<String> had) {
        try {
            Set<String> now = settled();
            if (now.equals(had) && !presets.unfinished(now)) return List.of();   // 대부분의 일: 선언을 읽지 않는다
            List<Declared.Item> declared = declared();
            return presets.follow(had, now, declared, placeable(declared));
        } catch (IOException e) {
            Log.w(TAG, "위젯 배치를 맞추지 못함", e);
            return List.of();
        }
    }

    /** 엔진이 안 된다고 했다. 답 없이 꺼졌으면 하다 만 것을 바로 되돌리거나 끝낸다 */
    private Result failed(GuestEngine.Answer a, String id) throws IOException, InterruptedException {
        List<String> lines = new ArrayList<>(before);
        String why;
        switch (a.end()) {
            case BUSY -> why = Texts.get(R.string.ext_why_busy);
            case LOST -> {
                synchronized (this) { why = Texts.get(cancelled && work != Work.REMOVE ? R.string.ext_why_cancelled : R.string.ext_why_lost); }
                GuestEngine.Answer undone = steady("recover");
                if (undone.end() == GuestEngine.End.DONE) lines.addAll(EngineText.lines(undone.json()));
                else lines.add(Texts.get(R.string.ext_undo_later));
            }
            default -> {
                why = EngineText.reason(a.error());
                String ext = a.error().optString("ext", id);
                if (!ext.equals(id)) why = Texts.get(R.string.ext_dep_misfit, ext, why);
            }
        }
        // 제거는 되돌리지 않는다. 하다가 그만둔 것은 다음에 끝낸다 (규격 5.3)
        if (a.end() == GuestEngine.End.FAILED) lines.add(Texts.get(work == Work.REMOVE ? R.string.ext_undo_later : work == Work.INSTALL ? R.string.ext_undone : R.string.ext_update_undone));
        lines.addAll(EngineText.lines(a.json()));
        return new Result(false, Texts.get(work.failed, why), lines);
    }

    /** 이 목록과 지금 깔린 것을 견준 것. 파일을 읽으므로 메인 스레드에서 부르지 않는다 */
    public Market market(Catalog.View view) throws IOException { 
        return new Market(view, port, phone.read().values().stream().filter(PhoneRecords.Entry::broken).collect(Collectors.toList()), busy());
    }

    /** 개발자 옵션에서 넣은 주소의 저장소에 어떤 확장이 있나 (결정 92). 깔지는 않는다: 깔 때 {@link #install} 이 다시 받아 처음부터 본다 */
    RepositoryLook look(Catalog from, Repository r, BooleanSupplier stopped) throws IOException {
        Runnable release = port.awake();
        try { return RepositoryLook.at(from, r, new File(port.work() + "-look"), stopped); } finally { release.run(); }
    }

    // ================= 제거 =================
    /** 제거하기 전에 사람에게 물을 것. 알 수 없으면 까닭을 {@link ShownFailure} 로 던진다 */
    public Removal planRemoval(String id) throws IOException, InterruptedException {
        return asking(() -> plan(id));
    }

    private interface Question<T> { T ask() throws IOException, InterruptedException; }

    /** 묻기 전에 알아보는 일 하나의 처음과 끝 */
    private <T> T asking(Question<T> q) throws IOException, InterruptedException {
        if (!begin()) throw new ShownFailure(Texts.get(R.string.ext_why_busy));
        try {
            at(Stage.GETTING);
            String other = port.otherWork();   // 잡은 뒤에 본다 (recover 와 같은 까닭)
            if (other != null) throw new ShownFailure(Texts.get(R.string.ext_why_other_work, other));
            tell(settle());
            Files.createDirectories(port.work().toPath());
            return q.ask();
        } finally {
            end();
        }
    }

    /** 되돌릴 것이 없는 엔진 일이 안 된 까닭 */
    private static String why(GuestEngine.Answer a) {
        return a.end() == GuestEngine.End.LOST ? Texts.get(R.string.ext_why_lost) : a.end() == GuestEngine.End.BUSY ? Texts.get(R.string.ext_why_busy) : EngineText.reason(a.error());
    }

    private Removal plan(String id) throws IOException, InterruptedException {
        Removal plan = onlyOnPhone(id) ? phonePlan(id) : enginePlan(id);
        for (AppFeatures.Feature f : unused(plan.all())) plan.data.add(f.data());
        if (themes.wears(plan.all())) plan.changed.addAll(themes.changed());
        plan.open.addAll(port.open(plan.all()));
        return plan;
    }

    /** 폰에만 있는 확장. 함께 지울 것은 엔진의 {@code group} 과 같은 규칙으로 고른다 (결정 21) */
    private Removal phonePlan(String id) {
        Map<String, Records.Entry> left = phone.alone(Records.read(port.guestHome()));
        left.remove(id);
        List<String> dependents = new ArrayList<>(), orphans = new ArrayList<>();
        for (Records.Entry e; (e = first(left, x -> x.depends().stream().anyMatch(d -> !d.optional() && (d.id().equals(id) || dependents.contains(d.id()))))) != null; left.remove(e.id())) dependents.add(e.id());
        // 권할 뿐인 의존도 기대는 것으로 친다
        for (Records.Entry e; (e = first(left, x -> x.auto() && left.values().stream().noneMatch(o -> o.depends().stream().anyMatch(d -> d.id().equals(x.id()))))) != null; left.remove(e.id())) orphans.add(e.id());
        return new Removal(id, dependents, orphans, new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
    }

    private static Records.Entry first(Map<String, Records.Entry> all, Predicate<Records.Entry> p) { return all.values().stream().filter(p).findFirst().orElse(null); }

    private Removal enginePlan(String id) throws IOException, InterruptedException {
        if (bare()) throw new ShownFailure(Texts.get(R.string.ext_fit_ubuntu));   // settle 과 같은 까닭
        GuestEngine.Answer a = steady("plan-uninstall", id);
        if (a.end() != GuestEngine.End.DONE) throw new ShownFailure(why(a));
        JSONObject r = a.result();
        return new Removal(id, EngineText.strings(r, "dependents"), EngineText.strings(r, "orphans"), EngineText.strings(r, "changed"), new ArrayList<>(EngineText.strings(r, "data")), new ArrayList<>());
    }

    /** 이것들을 지우면 아무도 쓰지 않게 되는 앱 기능. 남는 확장의 manifest 를 읽지 못하면 쓰는 것으로 친다 (규격 5.3: 확실하지 않으면 지우지 않는다) */
    private List<AppFeatures.Feature> unused(Collection<String> removing) {
        Set<String> gone = new HashSet<>(), kept = new HashSet<>();
        for (Records.Entry e : installed().values()) {
            boolean goes = removing.contains(e.id());
            try {
                (goes ? gone : kept).addAll(Fit.builtins(manifest(e)));
            } catch (IOException bad) {
                Log.w(TAG, e.id() + " 이 쓰는 앱 기능을 알 수 없음", bad);
                if (!goes) return List.of();
            }
        }
        gone.removeAll(kept);
        return gone.stream().map(AppFeatures.Feature::of).filter(f -> f != null && !port.carried(f)).collect(Collectors.toList());
    }

    /**
     * 지운다 (규격 5.3). 물을 것은 부르는 쪽이 {@link #planRemoval} 로 이미 물었다: 사람이 화면에서 누른 일만 이리 온다. 메인 스레드에서 부르지 않는다
     *
     * @param dependents  이것이 꼭 있어야 하는 확장도 함께. false 인데 그런 확장이 있으면 거절한다
     * @param purge       설정·상태·데이터도 지운다 ('같이 지우기')
     * @param keepChanged 설치 뒤에 바뀐 파일을 되돌리지 않고 지금 그대로 둔다
     */
    public Result remove(String id, boolean dependents, boolean purge, boolean keepChanged) {
        return one(Work.REMOVE, null, () -> {
            Removal plan = plan(id);
            if (!dependents && !plan.dependents.isEmpty()) return needed(plan);
            return uninstall(plan, name(installed().get(id), id), dependents, purge, keepChanged);
        });
    }

    /**
     * Claude 가 청한 제거. 물어야 하는 것이면 지워질 것을 확인창에 다 보이고 허용받은 뒤에만 지운다. 묻는 동안 일의 자리를 놓지 않으므로 보인 것과 지우는 것이 같다.
     * 바뀐 파일을 되돌릴지는 사람이 그 창에서 고른다 (규격 3.3). 나머지는 {@link #remove} 와 같다
     */
    Result remove(ByAgent agent, String id, boolean dependents, boolean purge) {
        return one(Work.REMOVE, agent, () -> {
            Removal plan = plan(id);
            if (!dependents && !plan.dependents.isEmpty()) return needed(plan);
            Records.Entry old = installed().get(id);
            if (old == null) return refused(Texts.get(R.string.ext_why_not_installed));
            String name = name(old, id);
            checkCancelled();
            if (!mustAsk(plan, purge, official(old, phone.read().get(id)))) {
                Log.i(TAG, "데이터를 남기는 공식 확장의 제거라 묻지 않음: " + id);
                return tell(uninstall(plan, name, false, false, false));
            }
            Log.i(TAG, "제거 확인을 기다림: " + plan.all() + (purge ? " 데이터까지" : ""));
            Notices.Answer answer = ask(Consent.removal(plan, name, old.version(), purge));
            Log.i(TAG, id + " 제거 확인 → " + answer.outcome());
            if (answer.outcome() != Outcome.ALLOWED) return refused(why(answer.outcome()));
            checkCancelled();   // 허용과 같은 때에 온 그만두기
            Result r = uninstall(plan, name, dependents, purge, answer.option());
            if (!r.done || plan.changed.isEmpty()) return r;
            List<String> lines = new ArrayList<>(r.lines);
            lines.add(Texts.get(answer.option() ? R.string.ext_removal_kept : R.string.ext_removal_restored));
            return new Result(true, r.title, lines);
        });
    }

    /**
     * Claude 가 청한 제거를 물어야 하나. 데이터까지 지우는 것은 묻는다 (결정 36). 청한 확장 하나만 깨끗이 없어지는 것이 아니면 그것도 묻는다:
     * 다른 확장이 함께 지워지거나, 바뀐 파일을 어떻게 할지 골라야 하거나 (규격 5.3 의 1), 열어 둔 프로그램이 닫히거나, 공식이 아니라 다시 깔 때 같은 것을 받는다고 할 수 없는 것
     *
     * @param official {@link #official}. 게스트의 기록만 공식이라고 하는 것은 공식이 아니다
     */
    private static boolean mustAsk(Removal plan, boolean purge, boolean official) {
        return purge || plan.all().size() > 1 || !plan.changed.isEmpty() || !plan.open.isEmpty() || !official;
    }

    /** Claude 가 청해 묻지 않고 한 일을 지난 알림에 남긴다: 사람이 누르지 않은 일이라 알 길이 이것뿐이다. 사람이 한 일이면 아무 일 없다 */
    private Result tell(Result r) {
        if (by != null) notices.tell(Texts.get(R.string.ext_told_agent, r.title));
        return r;
    }

    private Result needed(Removal plan) { return refused(Texts.get(R.string.ext_why_needed, String.join(", ", plan.dependents))); }

    /** 물을 것을 다 물었다: 여기서만 지운다. name 은 지우면 읽을 곳이 없어 미리 받는다 */
    private Result uninstall(Removal plan, String name, boolean dependents, boolean purge, boolean keepChanged) throws IOException, InterruptedException {
        String id = plan.id;
        List<AppFeatures.Feature> unused = purge ? unused(plan.all()) : List.of();
        if (onlyOnPhone(id)) return around(plan.all(), keepChanged, () -> {
            gone(plan.all(), unused);
            List<String> lines = new ArrayList<>(before);
            if (plan.all().size() > 1) lines.add(Texts.get(R.string.ext_with_removed, String.join(", ", plan.all().subList(1, plan.all().size()))));
            return new Result(true, Texts.get(work.done, name), lines);
        });
        List<String> args = new ArrayList<>(List.of("uninstall", id, "--changed", keepChanged ? "keep" : "restore"));
        if (purge) args.add("--purge");
        if (dependents) args.add("--with-dependents");
        return around(plan.all(), keepChanged, () -> {
            GuestEngine.Answer a = steady(args.toArray(new String[0]));
            if (a.end() != GuestEngine.End.DONE) {
                Result r = failed(a, id);
                // 엔진이 도중에 꺼졌으면 recover 가 마저 지웠다
                if (a.end() != GuestEngine.End.LOST || Records.read(port.guestHome()).containsKey(id)) return r;
                gone(plan.all(), unused);
                return new Result(true, Texts.get(work.done, name), r.lines);
            }
            gone(plan.all(), unused);
            List<String> lines = new ArrayList<>(before);
            String with = EngineText.with(a.result());
            if (!with.isEmpty()) lines.add(Texts.get(R.string.ext_with_removed, with));
            lines.addAll(EngineText.lines(a.json()));
            return new Result(true, Texts.get(work.done, name), lines);
        });
    }

    /** 지웠다: 폰의 장부에서 빼고, 같이 지우기로 한 앱 기능의 데이터와 그 확장들의 타일에 둔 아이콘 이미지를 지운다 */
    private void gone(List<String> all, List<AppFeatures.Feature> unused) throws IOException {
        phone.drop(all);
        unused.forEach(port::erase);
        port.removed(all);
    }

        /** 깔린 것 모두. 우분투 없이 폰에만 있는 것도 든다. 파일을 읽는다 */
    Map<String, Records.Entry> installed() { return phone.with(Records.read(port.guestHome())); }

    /**
     * 확장이 띄운 프로그램이지만 MCP 를 써도 되나 (#148, ADR-0048): 확장이 연 터미널 안에서 사람이 띄웠고, 그 확장이 깔 때 허락받았고,
     * 터미널을 열게 한 다른 확장도 모두 그렇다 (스타터의 앱 단축키). 파일을 읽고 해시를 낸다
     *
     * @param developer 개발자 옵션이 켜져 있다: 그동안은 파일에서 깐 확장도 공식 확장처럼 받는다 (#216, 개인 확장의 길)
     */
    public boolean mayUseMcp(GuestCaller.Callers by, boolean developer) {
        GuestCaller.Terminal t = by.terminal();
        if (t == null) return false;
        Map<String, Records.Entry> records = Records.read(port.guestHome());
        Map<String, PhoneRecords.Entry> ledger = phone.read();
        for (String id : t.openedBy()) if (granted(records.get(id), ledger.get(id), developer) == null) return false;
        Manifest m = granted(records.get(t.extension()), ledger.get(t.extension()), developer);
        return m != null && Manifest.TERMINAL.equals(m.mcp());
    }

    /**
     * 서버의 에이전트를 이어 주는 확장의 프로그램인가 (#210): 조상을 끝까지 읽었고 그 가운데 확장이 하나뿐이고, 터미널 안이 아니고, 깔 때
     * {@code permissions.mcp: "servers"} 를 허락받았다. 공식이거나, 파일에서 깔았고 개발자 옵션이 켜져 있다 (#216). 어느 서버를 허용했는지는 그 확장이 쥔다.
     * 파일을 읽고 해시를 낸다
     */
    public boolean mayServeServers(GuestCaller.Callers by, boolean developer) {
        if (!by.whole() || by.terminal() != null || by.extensions().size() != 1) return false;
        String id = by.extensions().get(0);
        Manifest m = granted(Records.read(port.guestHome()).get(id), phone.read().get(id), developer);
        return m != null && Manifest.SERVERS.equals(m.mcp());
    }

    /**
     * 공식으로 깔린 것이(developer 면 파일에서 깐 것도) 깔 때 허락받은 manifest. 아니면 null. 남겨 둔 묶음까지 본다:
     * 공식 목록의 id·판·해시를 제 기록에 그대로 적은 것은 장부가 공식이라고 해도 폰에 그 묶음이 없다.
     * 파일에서 깐 것은 개발자 옵션을 켠 사람이 본인 확인과 "확인 안 됨" 확인창을 지나 깐 것이다. 끄면 그 자리에서 받지 않는다
     */
    private Manifest granted(Records.Entry now, PhoneRecords.Entry kept, boolean developer) {
        if (!official(now, kept) && !(developer && filed(now, kept))) return null;
        try {
            return allowed(kept);
        } catch (IOException e) {
            Log.w(TAG, kept.id() + " 의 남겨 둔 묶음을 읽지 못해 MCP 를 막음", e);
            return null;
        }
    }

    private Manifest allowed(PhoneRecords.Entry kept) throws IOException { return phone.allowed(kept, new ManifestReader(port.schema())); }

    /** 파일에서 깐 것이 깔려 있다. 게스트의 기록과 폰의 장부가 같은 묶음을 말해야 한다: 게스트는 제 기록의 출처를 고칠 수 있다 */
    private static boolean filed(Records.Entry now, PhoneRecords.Entry kept) {
        return PhoneRecords.agree(now, kept) && kept.origin().equals(Origin.FILE.text());
    }

    /** 공식 목록에서 깐 것이 깔려 있다. 게스트의 기록과 폰의 장부가 같은 묶음을 말해야 한다 */
    private static boolean official(Records.Entry now, PhoneRecords.Entry kept) {
        return PhoneRecords.agree(now, kept) && kept.origin().equals(Origin.OFFICIAL_TEXT);
    }

    // ================= 우분투가 바뀐 뒤 =================
    /** 우분투가 새로 깔렸다: 엔진이 일한 적이 없고, 기록에 있는 확장의 설치 폴더가 하나도 없다. 우분투가 없으면 아직 모른다 */
    private boolean fresh(Map<String, Records.Entry> records) {
        return port.device().ubuntu() != Fit.Ubuntu.NONE && !Records.settled(port.guestRoot()) && records.values().stream().noneMatch(this::placed);
    }

    private boolean placed(Records.Entry e) { return new File(port.guestRoot(), e.dir()).isDirectory(); }

    /** 우분투가 바뀌었는데 아직 장부에 옮기지 않았다 */
    private boolean unsettled() {
        if (port.device().ubuntu() == Fit.Ubuntu.NONE) return false;
        Map<String, Records.Entry> records = Records.read(port.guestHome());
        return phone.restored() || !Records.settled(port.guestRoot()) && !(records.isEmpty() && phone.read().isEmpty());
    }

    /** 폰의 장부를 게스트의 기록에 맞춘다. 우분투가 없으면 맞출 것이 없고, 바뀐 판의 옛 묶음만 치운다 */
    private void follow() throws IOException {
        if (bare()) {
            try { phone.tidy(); } catch (IOException e) { Log.w(TAG, "쓰지 않는 묶음을 치우지 못함", e); }
            return;
        }
        Map<String, Records.Entry> records = Records.read(port.guestHome());
        phone.follow(records, fresh(records), this::placed, r -> port.listed(r.id(), r.version(), r.digest()));
    }

    /**
     * 엔진의 일이 끝났다. 놓아 주기({@link Port#hold}) 전에 맞춘다: 놓으면 앱이 쥔 목록({@link Declared})을 다시 읽고, 거기서 장부와 견준다.
     * 뒤에 맞추면 방금 깐 확장이 장부에 없어 검색창이 켜지지 않는다. 안 되더라도 하던 일은 된 것이고, 다음 일이 시작할 때 다시 맞춘다
     */
    private void followed() { try { follow(); } catch (IOException e) { Log.w(TAG, "폰의 확장 장부를 고치지 못함", e); } }

    /**
     * 공식 목록을 새로 받았다. 출처를 몰라 비워 둔 확장이 거기 있으면 다음 확장 일을 기다리지 않고 장부에 적는다.
     * 하는 일이 있으면 그 일이 끝나며 적는다. 파일을 읽으므로 뒷 스레드에서
     */
    void listReceived() {
        if (phone.read().values().stream().noneMatch(e -> e.origin().isEmpty() && port.listed(e.id(), e.version(), e.digest())) || !begin()) return;
        try {
            if (port.otherWork() != null) return;
            followed();
            port.hold(List.of()).run();   // 내릴 것은 없다: 앱이 쥔 목록을 다시 읽어 검색창이 켜지게
        } finally {
            end();
        }
    }

    private boolean lost(String id) {
        PhoneRecords.Entry e = phone.read().get(id);
        return e != null && (e.due() || e.broken());
    }

    /** 우분투 없이 깔렸거나, 우분투와 함께 기록까지 없어진 확장: 지울 것은 폰의 것뿐이다 */
    private boolean onlyOnPhone(String id) { return phone.read().containsKey(id) && !Records.read(port.guestHome()).containsKey(id); }

    /** 우분투가 바뀐 뒤 다시 깔지 않았거나 못 깐 확장: id → 판 (규격 5.5 의 '고장'). 게스트에 기록이 없는 것도 든다. 마켓은 {@link #market} 이 같은 것을 준다 */
    public Map<String, String> broken() {
        return phone.read().values().stream().filter(PhoneRecords.Entry::broken).collect(Collectors.toMap(PhoneRecords.Entry::id, PhoneRecords.Entry::version));
    }

    /**
     * 우분투를 다시 깔거나 백업에서 가져온 뒤, 깔려 있던 확장을 다시 깔지 한 번 묻고 깐다 (규격 5.4). 깔 때 남겨 둔 묶음을 쓰므로 그 판 그대로다.
     * 하나가 안 되어도 나머지는 깐다: 안 된 것과 그것이 꼭 있어야 하는 것은 '고장' 이 된다. 거절하면 없어진 것이 모두 '고장' 이다.
     * 공식 목록이 내린 것은 빼고 묻고, 무엇을 왜 뺐는지 그 창에 보인다. 답이 없었으면 다음에 다시 묻는다. 데스크탑이 있어야 하는 확장은 데스크탑이 깔린 뒤에 묻는다.
     * 다 끝날 때까지 돌아오지 않는다. 알릴 것이 없으면 null
     */
    public Result again() {
        if (!unsettled() && phone.read().values().stream().noneMatch(PhoneRecords.Entry::due) || busy() || port.otherWork() != null) return null;
        return one(Work.BACK, null, () -> new Back().run());
    }

    public void againAndTell() {
        Result r = again();
        if (r == null) return;
        Log.i(TAG, "우분투가 바뀐 뒤: " + r);
        notices.post(PocketopRequest.act("ext-back", r.title, String.join("\n", r.lines), Texts.get(R.string.page_ok)), a -> { });
    }

    /** {@link #again} 한 번 */
    private final class Back {
        private final Map<String, Records.Entry> records = Records.read(port.guestHome());
        private final Map<String, PhoneRecords.Entry> due = phone.read();
        private final Map<String, Ready> ready = new TreeMap<>();
        /** 데스크탑을 기다리는 것 · 다시 깔 수 없는 것 */
        private final Set<String> waiting = new HashSet<>(), bad = new HashSet<>();
        private final List<String> lines = new ArrayList<>(before);
        /** 공식 목록이 내려서 뺀 것: 확인창에 보일 줄 */
        private final List<String> left = new ArrayList<>();
        /** 다시 깔기를 허용받았다 */
        private boolean allowed;

        Result run() throws IOException, InterruptedException {
            due.values().removeIf(e -> !e.due());
            Fit.Ubuntu have = port.device().ubuntu();
            if (have == Fit.Ubuntu.NONE) return null;
            before = List.of();   // lines 에 옮겼다
            for (PhoneRecords.Entry e : due.values()) {
                if (e.ubuntu().equals("desktop") && have != Fit.Ubuntu.DESKTOP) waiting.add(e.id());
                else try { ready.put(e.id(), open(e)); } catch (BadManifestException x) {
                    Log.w(TAG, e.id() + " 의 남겨 둔 묶음이 규격에 맞지 않음", x);
                    bad(e.id(), Fit.BROKEN.get());
                } catch (IOException x) { bad(e.id(), FailureText.text(x)); }
            }
            leaveWithdrawn();
            List<Ready> order = checked();
            if (order == null) return refused(Texts.get(R.string.ext_why_lost));
            if (order.isEmpty()) return bad.isEmpty() && lines.isEmpty() ? null : result(0);
            List<String> ids = order.stream().map(r -> r.candidate.id()).collect(Collectors.toList());
            Log.i(TAG, "우분투가 바뀌어 다시 깔지 물음: " + ids);
            Outcome answer = ask(Consent.again(order.stream().map(r -> item(r, Map.of())).collect(Collectors.toList()), left)).outcome();
            Log.i(TAG, "다시 깔기 → " + answer);
            if (answer == Outcome.DENIED) for (String id : ids) phone.settled(List.of(id), !here(id));   // 가져온 우분투에 멀쩡히 있는 것은 고장이 아니다
            if (answer != Outcome.ALLOWED) return bad.isEmpty() && lines.isEmpty() ? null : result(0);
            allowed = true;
            port.catalog(true);   // 답을 기다린 것이 몇 분일 수 있다
            return install(order);
        }

        /** 공식 목록이 내린 것을 뺀다. 망이 없으면 마지막으로 받은 목록으로 보고, 그것도 없으면 아무것도 빼지 않는다 */
        private void leaveWithdrawn() throws IOException {
            if (ready.isEmpty()) return;   // 물을 것이 없으면 망을 쓰지 않는다: 화면이 보일 때마다 온다
            Catalog.View list = port.catalog(true);
            for (Ready r : List.copyOf(ready.values())) {
                String id = r.candidate.id(), why = withdrawn(list, due.get(id));
                if (why == null) continue;
                left.add(Texts.get(R.string.ext_back_withdrawn, Consent.name(r.candidate.manifest()), why.replace('\n', ' ')));
                bad(id, Texts.get(R.string.market_gone, why));
            }
        }

        private Result install(List<Ready> order) throws IOException, InterruptedException {
            int done = 0;
            for (Ready r : order) {
                String id = r.candidate.id(), withdrawn = withdrawn(port.catalog(false), due.get(id)), missing = missing(r);
                if (withdrawn != null) {
                    bad(id, Texts.get(R.string.market_gone, withdrawn));
                    continue;
                }
                if (missing != null) {
                    bad(id, Texts.get(R.string.ext_back_needs, missing));
                    continue;
                }
                Records.Entry old = records.get(id);
                work = old == null ? Work.INSTALL : Work.AGAIN;
                Result one;
                try {
                    one = allowed(r, List.of(r), old, due.get(id).auto());
                } catch (InterruptedException e) {   // 사람이 그만뒀다: 남은 것은 다시 묻지 않는다
                    bad(id, Texts.get(R.string.ext_why_cancelled));
                    continue;
                } catch (NotReceived e) {   // 바꾼 것이 없다. 나머지는 깐다
                    Log.w(TAG, id + " 의 자산을 받지 못함", e);
                    bad(id, FailureText.text(e));
                    continue;
                }
                if (one.done) done++;
                else bad(id, one.title);
                lines.addAll(one.lines);
            }
            return result(done);
        }

        private Result result(int done) {
            return bad.isEmpty() ? new Result(true, Texts.get(R.string.ext_back_done, done), lines) : new Result(false, Texts.get(R.string.ext_back_failed, bad.size()), lines);
        }

        /** 남겨 둔 묶음을 연다. 없거나 그 묶음이 아니면 다시 받아야 하는 것이다 */
        private Ready open(PhoneRecords.Entry e) throws IOException {
            File dir = phone.bundle(e.digest());
            if (e.digest().isEmpty() || !dir.isDirectory()) throw new ShownFailure(Texts.get(R.string.ext_back_no_bundle));
            return ready(Offer.kept(Bundle.kept(dir), e), head -> {
                if (!head.id().equals(e.id()) || !head.version().equals(e.version())) throw new ShownFailure(Texts.get(R.string.ext_back_no_bundle));
            });
        }

        /** 다시 깔지 못한다. 가져온 우분투에 멀쩡히 있는 것은 고장이 아니라 그대로 쓰고, 허용받기 전이면 알릴 것도 없다 */
        private void bad(String id, String why) throws IOException {
            boolean here = here(id);
            ready.remove(id);
            phone.settled(List.of(id), !here);
            if (here && !allowed) {
                Log.i(TAG, id + " 은(는) 다시 깔 수 없지만 멀쩡해 그대로 씀: " + why);
                return;
            }
            bad.add(id);
            lines.add(id + ": " + why);
        }

        /** 게스트에 제대로 있다. 깔다가 실패하면 바뀌므로 지금의 기록을 본다 */
        private boolean here(String id) {
            Records.Entry e = Records.read(port.guestHome()).get(id);
            return e != null && e.installed() && placed(e);
        }

        /** 꼭 있어야 하는데 없는 의존의 id. 없으면 null */
        private String missing(Ready r) {
            for (Depend d : Depend.of(r.candidate.manifest())) if (!d.optional() && !ready.containsKey(d.id()) && !here(d.id())) return d.id();
            return null;
        }

        /** 깔 차례로, 엔진도 된다고 한 것만. 안 되는 것은 {@link #bad} 로 뺀다. 엔진이 답 없이 꺼졌으면 null */
        private List<Ready> checked() throws IOException, InterruptedException {
            port.writeOwnedFiles();
            while (true) {
                List<Ready> order = order();
                if (order.isEmpty()) return order;
                List<String> args = new ArrayList<>(List.of("check"));
                for (Ready r : order) {
                    args.add(r.bundle.dir.getPath());
                    if (records.containsKey(r.candidate.id())) args.add("--again");
                }
                GuestEngine.Answer a = engine(args.toArray(new String[0]));
                checkCancelled();
                if (a.end() == GuestEngine.End.DONE) return order;
                String ext = a.error() == null ? "" : a.error().optString("ext");
                if (!ready.containsKey(ext)) {
                    if (a.end() == GuestEngine.End.LOST || a.end() == GuestEngine.End.BUSY) return null;
                    throw new ShownFailure(EngineText.reason(a.error()));
                }
                bad(ext, EngineText.reason(a.error()));
            }
        }

        private List<Ready> order() throws IOException {
            List<Ready> out = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (String id : List.copyOf(ready.keySet())) visit(id, seen, out);
            return out;
        }

        /** 의존이 먼저 (권하는 것도). 기다리는 것에 기대면 함께 기다린다 */
        private void visit(String id, Set<String> seen, List<Ready> out) throws IOException {
            Ready r = ready.get(id);
            if (r == null || !seen.add(id)) return;
            List<Depend> depends = Depend.of(r.candidate.manifest());
            for (Depend d : depends) visit(d.id(), seen, out);
            if (depends.stream().anyMatch(d -> !d.optional() && waiting.contains(d.id()))) {
                waiting.add(id);
                ready.remove(id);
                return;
            }
            String missing = missing(r);
            if (missing != null) bad(id, Texts.get(R.string.ext_back_needs, missing));
            else out.add(r);
        }
    }

    // ================= 테마 (규격 3.7) =================
    /** 깔린 것이 선언한 것. 앱이 쥔 목록({@link Declared#now})은 일이 다 끝난 뒤에야 바뀌어 여기서는 새로 읽는다 */
    private List<Declared.Item> declared() {
        return Declared.read(new Declared.Port() {
            @Override public Map<String, Records.Entry> records() { return installed(); }
            @Override public PhoneRecords phone() { return phone; }
            @Override public Fit.Ubuntu ubuntu() { return port.device().ubuntu(); }
            @Override public File guestRoot() { return port.guestRoot(); }
            @Override public byte[] schema() throws IOException { return port.schema(); }
        });
    }

    /** 벗기기 전에(다른 테마로 바꿀 때도) 사람에게 물을 것: 입힌 뒤에 바뀐 것. 비어 있으면 묻지 않는다. 알 수 없으면 까닭을 {@link ShownFailure} 로 던진다 */
    public List<String> planTheme() throws IOException, InterruptedException { return asking(themes::changed); }

    /**
     * 테마를 입힌다. 메인 스레드에서 부르지 않는다
     *
     * @param theme {@link Theme#key}
     * @param keep  입고 있던 테마를 벗길 때, 입힌 뒤에 바뀐 것은 그대로 둔다 ({@link #planTheme} 의 답)
     */
    public Result wear(String theme, boolean keep) { return one(Work.THEME_ON, null, () -> dress(() -> themes.wear(theme, keep))); }

    /** 입은 테마를 벗긴다. 메인 스레드에서 부르지 않는다 */
    public Result undress(boolean keep) { return one(Work.THEME_OFF, null, () -> dress(() -> themes.takeOff(keep))); }

    /**
     * 데스크탑이 떴다. 한 번도 뜨지 않은 데스크탑에는 바탕화면이 없어 테마의 배경화면을 걸지 못했다: 이제 건다.
     * 미룬 것이 없으면 엔진을 부르지 않고, 다른 일이 도는 중이면 데스크탑이 다음에 뜰 때 한다. 메인 스레드에서 부르지 않는다
     */
    public void desktopUp() {
        if (!Records.wallpaperWaits(port.guestHome()) || !begin()) return;
        try {
            if (port.otherWork() == null) new Desktop().run("theme-wallpaper");
        } catch (IOException e) {
            Log.w(TAG, "테마의 배경화면을 걸지 못함", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            end();
        }
    }

    private interface Dressing { List<String> run() throws IOException, InterruptedException; }

    private Result dress(Dressing task) throws IOException, InterruptedException {
        at(Stage.WORKING);
        List<String> lines = new ArrayList<>(before);
        lines.addAll(task.run());
        return new Result(true, Texts.get(work.done), lines);
    }

    /** 엔진의 테마 명령. 그만둘 수 없다: 하다 만 데스크탑은 되돌리는 데도 같은 시간이 든다 */
    private final class Desktop implements Themes.Desktop {
        @Override public boolean ready() { return port.device().ubuntu() == Fit.Ubuntu.DESKTOP; }
        @Override public List<String> on(Theme t, boolean again) throws IOException, InterruptedException {
            return EngineText.lines((again ? run("theme-on", t.ext(), t.id(), "--again") : run("theme-on", t.ext(), t.id())).json());
        }
        @Override public List<String> changed() throws IOException, InterruptedException { return EngineText.strings(run("theme-changed").result(), "changed"); }
        @Override public List<String> off(boolean keep) throws IOException, InterruptedException {
            return EngineText.lines(run("theme-off", "--changed", keep ? "keep" : "restore").json());
        }

        private GuestEngine.Answer run(String... args) throws IOException, InterruptedException {
            Files.createDirectories(port.work().toPath());
            GuestEngine.Answer a = steady(args);
            if (a.end() != GuestEngine.End.DONE) throw new ShownFailure(why(a));
            return a;
        }
    }

    /** 깔린 확장의 이름. 읽지 못하면 id */
    private String name(Records.Entry e, String id) {
        if (e == null) return id;
        try {
            return Consent.name(manifest(e));
        } catch (IOException failed) {
            return id;
        }
    }

    /** 깔린 확장의 manifest */
    private Manifest manifest(Records.Entry e) throws IOException {
        return new ManifestReader(port.schema()).full(StrictJson.parse(Files.readAllBytes(new File(e.folder(port.guestRoot()), Bundle.MANIFEST).toPath())));
    }

    // ================= 끊긴 뒤 =================
    /**
     * 지난번에 앱이나 폰이 꺼져 끊긴 일이 있으면 되돌리거나 끝낸다 (규격 5.1 "끊기면 되돌린다"). 없으면 엔진을 부르지 않는다.
     * 돌려주는 값: 사람에게 알릴 줄. 한 일이 없으면 비어 있다
     */
    public List<String> recover() {
        if (!unfinished() || !begin()) return List.of();
        try {
            if (port.otherWork() != null) return List.of();   // 잡은 뒤에 본다 (GuestInstall.start 와 같은 까닭): 앱이 뜰 때 끊긴 우분투 설치도 이어서 돈다. 그것이 끝나면 다시 불린다 (GuestInstall.Programs.workDone)
            return settle();
        } catch (IOException e) {
            Log.w(TAG, "끊긴 확장 일을 되돌리지 못함", e);
            return List.of();
        } catch (InterruptedException e) {
            return List.of();
        } finally {
            end();
        }
    }

    /**
     * {@link #recover} 의 속. 엔진이 안 됐으면 빈 것을 주고 다음에 다시 해 본다.
     * 엔진은 처음 일할 때 이 우분투를 제 것으로 적고, 그 뒤에는 새 우분투인지 알 수 없다. 그래서 장부를 먼저 맞추고,
     * 맞추지 못했거나(던진다) 우분투가 아직 없으면 엔진을 부르지 않는다
     */
    private List<String> settle() throws IOException, InterruptedException {
        Set<String> had = settled();
        List<String> lines = new ArrayList<>(settleEngine());
        // 테마는 확장이 다 정리된 뒤다: 그때 깔려 있는 것으로 다시 입힌다. 안 되더라도 다른 일을 막지 않고 다음에 다시 해 본다
        try { lines.addAll(themes.settle()); } catch (IOException e) { Log.w(TAG, "끊긴 테마 일을 끝내지 못함", e); }
        lines.addAll(layout(had));
        return lines;
    }

    private boolean unfinished() { return Records.unfinished(port.guestHome()) || unsettled() || themes.unfinished() || presets.unfinished(settled()); }

    private List<String> settleEngine() throws IOException, InterruptedException {
        if (bare()) return List.of();
        boolean unsettled = unsettled();
        follow();
        if (!Records.unfinished(port.guestHome()) && !unsettled) return List.of();
        Runnable release = port.awake();
        Runnable up = port.hold(List.of());   // 내릴 것은 없다: 하다 만 확장의 프로그램은 떠 있지 않다. 끝나면 되살아난 것을 띄운다
        try {
            Files.createDirectories(port.work().toPath());
            GuestEngine.Answer a = steady("recover");
            return a.end() == GuestEngine.End.DONE ? EngineText.lines(a.json()) : List.of();
        } finally {
            followed();
            up.run();
            release.run();
        }
    }

    /** 끊긴 일을 되돌렸다고 알린다 */
    public void recoverAndTell() { tell(recover()); }

    private void tell(List<String> lines) {
        if (lines.isEmpty()) return;
        Log.i(TAG, "끊긴 일: " + lines);
        notices.post(PocketopRequest.act("ext-recovered", Texts.get(R.string.ext_recovered_title), String.join("\n", lines), Texts.get(R.string.page_ok)), a -> { });
    }

    // ================= 디버그 =================
    /**
     * 디버그 인텐트 {@code ext} (docs/DEBUGGING.md). 목록에 올리지 않은 묶음을 실기로 시험하는 길이다. 설치는 여기서도 확인창을 지난다.
     * 명령 코어에 두지 않는 까닭: 거기 두면 저절로 MCP 도구가 된다
     *
     * @param file 게스트 경로 → 폰의 파일
     */
    @NotShown("디버그 인텐트의 답")
    public void debug(String command, Function<String, File> file, Consumer<String> answer) {
        String[] w = command.trim().split("\\s+");
        Set<String> rest = new HashSet<>(List.of(w).subList(Math.min(2, w.length), w.length));
        switch (w.length < 2 && !w[0].matches("cancel|list|recover|again|theme") ? "" : w[0]) {
            case "again" -> later(() -> { Result r = again(); return r == null ? "다시 깔 것이 없거나 아직 답하지 않음. 고장: " + broken() : text(r); }, answer);
            case "cancel" -> answer.accept(cancel() ? "그만두기를 보냄" : "도는 것이 없음");
            case "list", "recover" -> later(() -> raw(w[0]), answer);
            case "plan" -> later(() -> raw("plan-uninstall", w[1]), answer);
            case "install" -> {
                File tar = file.apply(w[1]);
                later(() -> text(install(offer(tar), rest, (id, from) -> {
                    File other = new File(tar.getParentFile(), id + ".tar.gz");
                    return other.exists() ? offer(other) : null;
                })), answer);
            }
            case "remove" -> later(() -> text(remove(w[1], rest.contains("with-dependents"), rest.contains("purge"), rest.contains("keep"))), answer);
            case "theme" -> later(() -> w.length < 2 ? themesText() : text(w[1].equals("off") ? undress(rest.contains("keep")) : wear(w[1], rest.contains("keep"))), answer);
            default -> answer.accept("쓰는 법: install <게스트 경로의 tar.gz> [함께 깔 권하는 의존의 id…] (의존은 같은 폴더의 <id>.tar.gz)"
                    + " · plan <id> · remove <id> [with-dependents] [purge] [keep] · theme [<id>/<테마>|off] [keep] · services · cancel · list · recover · again");
        }
    }

    /** 깔려 있는 테마, 입은 것의 기록, 벗길 때 물을 것 */
    @NotShown("디버그 인텐트의 답")
    private String themesText() {
        String asks;
        try { asks = planTheme().toString(); } catch (IOException | InterruptedException e) { asks = FailureText.of(TAG, "theme", e); }
        return Theme.of(declared(), port.guestRoot()).stream().map(Theme::key).collect(Collectors.toList()) + " 입음 " + port.pocketop().get(io.github.gjaku1031.pocketop.settings.PocketopSettings.THEME) + " 바뀐 것 " + asks
                + " 배경의 차례 " + port.pocketop().get(io.github.gjaku1031.pocketop.settings.PocketopSettings.PHONE_WALLPAPERS);
    }

    private static Offer offer(File tar) { return Offer.file(() -> Files.newInputStream(tar.toPath())); }

    @NotShown("디버그 인텐트의 답")
    private static String text(Result r) { return (r.done ? "" : "실패: ") + r.title + (r.lines.isEmpty() ? "" : " | " + String.join(" | ", r.lines)); }

    private static void later(Supplier<String> work, Consumer<String> answer) { new Thread(() -> answer.accept(work.get()), "pocketop-extension").start(); }

    /** 엔진의 답 그대로 */
    private String raw(String... command) {
        if (!begin()) return Texts.get(R.string.ext_why_busy);
        try {
            String other = port.otherWork();   // 잡은 뒤에 본다 (recover 와 같은 까닭)
            if (other != null) return Texts.get(R.string.ext_why_other_work, other);
            Files.createDirectories(port.work().toPath());
            GuestEngine.Answer a = steady(command);
            return a.end() + " " + a.json();
        } catch (IOException | InterruptedException e) {
            return FailureText.of(TAG, command[0], e);
        } finally {
            end();
        }
    }
}
