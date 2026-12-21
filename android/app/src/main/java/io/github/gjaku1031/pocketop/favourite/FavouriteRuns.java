package io.github.gjaku1031.pocketop.favourite;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 즐겨찾기 타일을 누른 뒤: 무엇이 도는 중이고 무엇이 왜 안 됐는지. 폰 화면이 다시 세워져도 남게 프로세스에 하나다 ({@code PocketopApp}).
 * 안 된 까닭은 다음에 누를 때까지 타일에 남는다: 잠깐 알림을 못 봤어도 폰에서 볼 수 있게.
 * 메인 스레드 전용. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class FavouriteRuns {
    /** 우분투에서 하는 쪽 ({@link AndroidFavouritePort}). ended 는 메인 스레드에서 한 번: 안 된 까닭, 잘 됐으면 null */
    public interface Port {
        /**
         * 데스크탑의 앱을 연다. front = 이미 앞에 있어도 내리지 않는다
         *
         * @param app   데스크탑 실행 항목의 id
         * @param front 이미 앞에 있어도 내리지 않는다
         * @param ended 끝나면 메인 스레드에서 한 번: 안 된 까닭, 잘 됐으면 null
         */
        void open(String app, boolean front, Consumer<String> ended);
        /**
         * 명령을 돌린다. 돌려주는 것은 그 명령이 띄운 것을 모두 끝내는 일
         *
         * @param command 사람이 적은 명령 그대로
         * @param ended   명령이 끝나면 메인 스레드에서 한 번: 안 된 까닭, 잘 됐으면 null
         * @return 그 명령이 띄운 것을 모두 끝내는 일 (아무 스레드에서 불러도 된다)
         */
        Runnable command(String command, Consumer<String> ended);
        /**
         * 폰 머리줄의 잠깐 알림
         *
         * @param text 보일 한 줄
         */
        void tell(String text);
    }

    /** 타일이 읽는 것: 도는 중인 것과, 안 된 것의 까닭 */
    public record State(Set<String> running, Map<String, String> failed) {
        public static final State NONE = new State(Set.of(), Map.of());
    }

    private static final class Run { Runnable stop; }

    private final Port port;
    private final Map<String, Run> running = new HashMap<>();
    private final Map<String, String> failed = new HashMap<>();
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();

    /**
     * 누름 기록을 만든다. 프로세스에 하나를 둔다 ({@code PocketopApp}).
     *
     * @param port 우분투에서 하는 쪽
     */
    public FavouriteRuns(Port port) { this.port = port; }

    /**
     * 타일이 그릴 상태의 사본.
     *
     * @return 도는 것의 id 와 안 된 것의 까닭 (바꿔도 이 안에는 닿지 않는다)
     */
    public State state() { return new State(new HashSet<>(running.keySet()), new HashMap<>(failed)); }

    /**
     * 상태가 바뀔 때 부를 것을 단다 (메인 스레드에서 부른다).
     *
     * @param r 부를 것
     */
    public void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것
     */
    public void removeObserver(Runnable r) { observers.remove(r); }
    private void changed() { for (Runnable r : observers) r.run(); }

    /**
     * 누른 명령이 아직 돈다
     *
     * @param id 타일 id ({@link Favourite#id})
     * @return 도는 중이면 참
     */
    public boolean running(String id) { return running.containsKey(id); }

    /**
     * 앱 타일. 여는 중에 다시 누른 것은 흘린다: 창이 둘 뜨지 않게
     *
     * @param f     앱 타일
     * @param front 이미 앞에 있어도 내리지 않는다
     */
    public void open(Favourite f, boolean front) {
        if (running(f.id())) return;
        Run r = begin(f);
        port.open(f.value(), front, why -> end(f, r, why));
    }

    /**
     * 명령 타일. 도는 중이면 흘린다 (멈추는 것은 {@link #stop})
     *
     * @param f 명령 타일
     */
    public void command(Favourite f) {
        if (running(f.id())) return;
        Run r = begin(f);
        r.stop = port.command(f.value(), why -> end(f, r, why));
    }

    private Run begin(Favourite f) {
        Run r = new Run();
        running.put(f.id(), r);
        failed.remove(f.id());
        changed();
        return r;
    }

    private void end(Favourite f, Run r, String why) {
        if (running.get(f.id()) != r) return;   // 사람이 멈췄거나 지운 것의 끝
        running.remove(f.id());
        if (why == null) changed();
        else failed(f, why);
    }

    /**
     * 타일에 까닭을 남기고 머리줄로도 알린다. 우분투 밖에서 하는 것(단축키, PC)의 실패도 이리로 온다
     *
     * @param f   안 된 타일
     * @param why 사용자에게 보일 까닭
     */
    public void failed(Favourite f, String why) {
        failed.put(f.id(), why);
        port.tell(Texts.get(R.string.favourite_failed, f.name(), why));
        changed();
    }

    /**
     * 이번에는 됐다: 앞의 까닭을 거둔다
     *
     * @param f 된 타일
     */
    public void worked(Favourite f) { if (failed.remove(f.id()) != null) changed(); }

    /**
     * 도는 명령을 멈춘다
     *
     * @param id 타일 id (도는 것이 없으면 아무것도 하지 않는다)
     */
    public void stop(String id) {
        Run r = running.remove(id);
        if (r == null) return;
        if (r.stop != null) r.stop.run();
        changed();
    }

    /**
     * 타일을 지웠거나 할 일을 바꿨다. 도는 명령은 멈추지 않는다: 지우는 것은 타일이지 하던 일이 아니다
     *
     * @param id 타일 id
     */
    public void forget(String id) {
        if (running.remove(id) != null | failed.remove(id) != null) changed();
    }

    /** 셸의 약속: 명령을 찾지 못함, 찾았지만 실행할 수 없음 */
    private static final int NOT_FOUND = 127, NOT_RUNNABLE = 126;
    private static final int MAX_SHOWN = 120;

    /**
     * 끝난 명령이 안 된 까닭. 됐으면 null. 신호로 끝난 것(창을 닫거나 Ctrl+C: 128 + 신호)은 실패로 치지 않되, 스스로 죽은 것
     * (메모리를 잘못 씀 139, 멈춤 134)은 실패다. 사람이 적은 명령이라 그 명령이 마지막으로 찍은 줄이 가장 쓸모 있는 까닭이다
     * @param output 명령이 찍은 글의 끝부분
     */
    static String why(int code, String output) {
        if (code == 0 || code == 129 || code == 130 || code == 137 || code == 141 || code == 143) return null;
        if (code == NOT_FOUND) return Texts.get(R.string.favourite_command_missing);
        if (code == NOT_RUNNABLE) return Texts.get(R.string.favourite_command_denied);
        String last = last(output);
        return last == null ? Texts.get(R.string.favourite_command_code, code) : last;
    }

    /** 글자가 있는 마지막 줄을 화면에 쓸 꼴로: 색 명령과 보이지 않는 글자를 뺀다. 없으면 null */
    static String last(String output) {
        String[] lines = output.replaceAll("\\u001b(\\[[0-9;?]*[ -/]*[@-~]|\\][^\\u0007\\u001b]*(\\u0007|\\u001b\\\\))", "").split("[\\r\\n]+");
        for (int i = lines.length - 1; i >= 0; i--) {
            StringBuilder b = new StringBuilder();
            lines[i].codePoints().map(c -> c == '\t' ? ' ' : c)
                    .filter(c -> Character.getType(c) != Character.CONTROL && Character.getType(c) != Character.FORMAT).limit(MAX_SHOWN).forEach(b::appendCodePoint);
            String s = b.toString().strip();
            if (!s.isEmpty()) return s;
        }
        return null;
    }
}
