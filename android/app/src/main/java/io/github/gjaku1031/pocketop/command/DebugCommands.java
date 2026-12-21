package io.github.gjaku1031.pocketop.command;

import android.content.Intent;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * adb 디버그 입구 (docs/DEBUGGING.md "앱 디버그 인텐트", PRD 결정 110): {@code am start -n io.github.gjaku1031.pocketop/.PocketopDebug --es pocketop "<명령>"}.
 * 인텐트에서 명령을 꺼내 지우고 명령 코어({@link PocketopCommands#debug}, 입구 {@link Entrance#ADB})로 넘기고, 답 한 줄을 남긴다
 * (logcat 태그 Pocketop, {@code pocketop <첫 낱말> → <답>}).
 * <p>
 * 0.6.0 전에는 키가 여덟(gui·guicmd·moon·web·font·mouse·pocketop·race)이고 pocketop 밖의 일곱은 명령 코어 밖에서 개발자 옵션만 보고 돌았다.
 * 이제 입구는 {@code pocketop} 하나다. 같은 명령이 있던 일은 그 명령으로 옮겼고({@code desktop open}·{@code capture}·{@code input}·{@code open}),
 * 나머지 진단은 이 등록표의 낱말로 남아 명령 {@code debug <낱말> [글]} 이 부른다 ({@link #add}: 등급 개발자 옵션, adb 입구만).
 * 옛 키로 보내면 돌리지 않고 옮긴 곳을 답한다.
 * <p>
 * PocketopActivity 의 두 진입점은 넘기기만 한다: Pocketop 이 떠 있지 않을 때 보낸 인텐트는 onCreate 로, 떠 있으면 onNewIntent 로 온다.
 * 실행은 메인 스레드에 미룬다: onCreate 가 세션에 붙고 모니터 화면을 띄우고 Activity 가 앞에 나온 뒤에 돈다.
 * <p>
 * 낱말 → 처리기 등록표: 여기는 꺼내기·관문·답 줄만 하고, 낱말의 해석과 실행은 각 주인이 붙인 처리기
 * ({@link DebugWords} 의 해석 + 주인의 일)가 한다. 붙이는 곳은 PocketopActivity({@code PocketopDebugWords})와 폰 화면({@code PhoneScreen#attachDebug}).
 * 낱말은 {@link #AREAS} 에 늘 있다: 주인이 떨어져 있으면 '모르는 명령' 이 아니라 '폰 화면 없음' 같은 주인 없음 답이다.
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class DebugCommands {
    /** adb 디버그 인텐트의 하나뿐인 키: 명령 코어로 간다 */
    public static final String POCKETOP = "pocketop";
    /** 0.6.0 에서 없앤 인텐트 키와 옮긴 곳 (보내면 돌리지 않고 이 글로 답한다) */
    static final Map<String, String> RETIRED = new LinkedHashMap<>();
    static {
        RETIRED.put("gui", "pocketop \"debug <낱말> …\" (모니터 앱은 desktop open·stream open, 잡기는 capture, 누르기·키는 input)");
        RETIRED.put("guicmd", "pocketop \"debug guicmd <셸 줄>\"");
        RETIRED.put("moon", "pocketop \"debug moon <명령>\"");
        RETIRED.put("web", "pocketop \"open <주소>\"");
        RETIRED.put("font", "pocketop \"debug font <명령>\"");
        RETIRED.put("mouse", "pocketop \"input move <x> <y>\"");
        RETIRED.put("race", "pocketop \"debug race <명령>\"");
    }
    /** 이름 = 낱말: 명령 전체를 받는 옛 키 (게스트 명령·스트리밍·글꼴) */
    public static final String GUICMD = "guicmd", MOON = "moon", FONT = "font";
    /** 끝나야 답하는 낱말 (연결 순간 경주: 뒷 스레드에서 돌고 끝나면 답) */
    public static final String RACE = "race";
    /** 닫혀 있을 때의 답 */
    static final String CLOSED = "실패: 디버그 인텐트는 설정의 개발자 옵션을 켜야 받음 (무시)";
    /** 주인 없음 답: 폰 화면의 낱말 (usage·headline·toast·page·monitor·notice·widget, 폰 화면이 떨어진 뒤) */
    static final String NO_POCKETOP = "폰 화면 없음";
    /**
     * 주인 없음 답: PocketopActivity 가 붙이는 낱말의 기본값이고, 명령 {@code debug} 를 Pocketop 화면이 없을 때 부른 답이다
     * (운영에서 Activity 는 onCreate 가 명령을 꺼내기 전에 붙이고 떼지 않는다)
     */
    public static final String NO_SCREEN = "Pocketop 화면 없음";

    /**
     * 진단 낱말과 주인이 없을 때의 답. 순서 = '모르는 명령' 줄과 명령 {@code debug} 의 도움말 차례.
     * 새 낱말은 여기 한 줄을 더하고 주인이 {@link #attach} 한다
     */
    static final Map<String, String> AREAS = new LinkedHashMap<>();
    static {
        for (String w : new String[]{GUICMD, MOON, FONT, RACE, "pocketopquit", "wireless", "pace", "guest", "guide", "mouse"}) AREAS.put(w, NO_SCREEN);
        for (String w : new String[]{"usage", "headline", "toast"}) AREAS.put(w, NO_POCKETOP);
        AREAS.put("mic", NO_SCREEN);
        AREAS.put("page", NO_POCKETOP);
        AREAS.put("monitor", NO_POCKETOP);
        for (String w : new String[]{"clip", "camera"}) AREAS.put(w, NO_SCREEN);
        AREAS.put("notice", NO_POCKETOP);
        for (String w : new String[]{"keyboard", "files", "shellinput"}) AREAS.put(w, NO_SCREEN);
        AREAS.put("widget", NO_POCKETOP);
        AREAS.put("crash", NO_SCREEN);
    }
    private static final String[] LATER_AREAS = {RACE};

    /** 처리기 하나: 받은 글을 해석해 일을 하고 답 한 줄. 받는 글은 낱말 뒤 글 (앞뒤 공백 없음) */
    public interface Word {
        /**
         * 낱말 하나를 처리한다. 메인 스레드에서 불린다.
         *
         * @param rest 낱말 뒤 글 (앞뒤 공백 없음, 없으면 "")
         * @return 답 한 줄 (한국어 로그 줄)
         */
        String run(String rest);
    }

    /** 끝나야 답하는 처리기 (pocketop·race): 뒷 스레드에서 돌고 끝나면 answer 에 답 */
    public interface Later {
        /**
         * 끝나야 답하는 일을 시작한다. 뒷 스레드에서 불리고, 끝나면 answer 를 한 번 부른다.
         *
         * @param command 낱말 뒤 글
         * @param answer  답 한 줄을 받는 것
         */
        void run(String command, Consumer<String> answer);
    }

    /** 인텐트의 문자열 extra 를 꺼내며 지운다 (진짜는 Intent, 시험은 Map) */
    interface Extras { String take(String key); }

    /** 명령 {@code debug} 가 지금 화면의 등록표에 닿는 길 (화면 층이 구현한다) */
    public interface Port {
        /**
         * 낱말 하나를 메인 스레드에서 돌리고 답을 기다린다.
         * @param area 낱말 ({@link #AREAS} 의 이름)
         * @param rest 낱말 뒤 글 (빈 글일 수 있다)
         * @return 답 한 줄. 화면이 없으면 {@link #NO_SCREEN}
         */
        String ask(String area, String rest);
    }

    private final Executor main;
    private final Consumer<String> reply;
    private final BooleanSupplier open;
    private final Map<String, Word> words = new HashMap<>();
    private final Map<String, Later> laters = new HashMap<>();
    private Later pocketop;

    /**
     * 디버그 인텐트의 받는 곳을 만든다.
     *
     * @param main 메인 스레드에서 다음 차례에 돌리기 (낱말은 Activity 가 앞에 나온 뒤에 돈다)
     * @param reply 답 한 줄 남기기 (운영: logcat 태그 Pocketop)
     * @param open 개발자 옵션이 켜졌는가 (ADR-0039). 인텐트는 앱을 앞으로 가져오므로 꺼져 있으면 명령을 꺼내기만 하고 돌리지 않는다.
     *                   보내는 쪽은 DUMP 권한을 단 입구({@link #DOOR})로 가려 폰의 다른 앱은 막는다
     */
    public DebugCommands(Executor main, Consumer<String> reply, BooleanSupplier open) {
        this.main = main;
        this.reply = reply;
        this.open = open;
    }

    // ================= 명령 =================
    /**
     * 명령 {@code debug <낱말> [글]}: 진단 낱말을 돌린다. 등급은 개발자 옵션이고 adb 입구에서만 된다 ({@link Command#adbOnly}):
     * 답이 한국어 로그 줄이고(결정 128 의 터미널 글이 아니다) 앱을 죽이거나 생체 확인을 건너뛰는 시험용 낱말이 있어서다.
     * @param cs 명령 표
     * @param port 지금 화면의 등록표에 닿는 길 (문서를 만들 때는 null)
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("debug", Texts.get(R.string.cmd_debug_title)).adbOnly().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_debug_desc))
                .choice("area", Texts.get(R.string.cmd_debug_area), true, AREAS.keySet().toArray(new String[0]))
                .optStr("words", Texts.get(R.string.cmd_debug_words))
                .check(call -> AREAS.containsKey(call.str("area")) ? null
                        : Texts.get(R.string.cmd_debug_bad_area, call.str("area"), String.join(" ", AREAS.keySet())))
                .body(call -> {
                    String a = port.ask(call.str("area"), call.str("words"));
                    return failed(a) ? Reply.fail(a.startsWith("실패: ") ? a.substring(4) : a, Exit.FAILED) : Reply.ok(a);
                }));
    }

    /** @return 처리기가 못 했다고 답했는가 (tools/debug/gui.sh 가 같은 머리로 가른다) */
    static boolean failed(String answer) {
        return answer.startsWith("실패:") || answer.startsWith("모르는 ") || answer.startsWith("쓰는 법:")
                || answer.equals(NO_SCREEN) || answer.equals(NO_POCKETOP);
    }

    // ================= 등록표 =================
    /**
     * 낱말의 처리기를 붙인다 (있던 것은 바꾼다).
     * @param word 낱말 ({@link #AREAS} 에 있고 끝나야 답하는 낱말이 아니어야 한다)
     * @param h 처리기
     */
    public void attach(String word, Word h) {
        if (!AREAS.containsKey(word) || isLater(word)) throw new IllegalArgumentException("디버그 낱말 목록에 없음: " + word);
        words.put(word, h);
    }

    /**
     * 끝나야 답하는 낱말(race)의 처리기를 붙인다.
     * @param word 낱말
     * @param h 처리기
     */
    public void attachLater(String word, Later h) {
        if (!isLater(word)) throw new IllegalArgumentException("늦게 답하는 낱말이 아님: " + word);
        laters.put(word, h);
    }

    /**
     * 인텐트의 {@code pocketop} 명령을 받을 곳 (명령 코어의 adb 입구).
     * @param h 처리기
     */
    public void pocketop(Later h) { pocketop = h; }

    /**
     * 붙인 낱말을 뗀다: 낱말은 남고 주인 없음으로 답한다.
     * @param word 낱말
     */
    public void detach(String word) { words.remove(word); laters.remove(word); }

    private static boolean isLater(String word) { return java.util.Arrays.asList(LATER_AREAS).contains(word); }

    /**
     * 낱말 하나를 메인 스레드 다음 차례에 돌리고 answer 에 답한다 (명령 {@code debug} 의 몸통이 부른다).
     * @param area 낱말
     * @param rest 낱말 뒤 글
     * @param answer 답을 받을 곳 (끝나야 답하는 낱말은 뒷 스레드에서 부를 수 있다)
     */
    public void ask(String area, String rest, Consumer<String> answer) {
        main.execute(() -> {
            Later l = laters.get(area);
            if (l != null) {
                try { l.run(rest.trim(), answer); } catch (RuntimeException ex) { answer.accept("실패: " + ex); }
            } else answer.accept(answer(area, rest));
        });
    }

    /**
     * 낱말 하나를 지금 이 스레드에서 돌린다 (끝나야 답하는 낱말은 주인이 없다고 답한다).
     * @param area 낱말
     * @param rest 낱말 뒤 글
     * @return 답 한 줄
     */
    String answer(String area, String rest) {
        String r = rest == null ? "" : rest.trim();
        if (!AREAS.containsKey(area)) return "모르는 명령: " + area + " (" + String.join("·", AREAS.keySet()) + ")";
        Word h = words.get(area);
        if (h == null) return AREAS.get(area);
        try {
            return h.run(r);
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {   // 숫자가 없거나 숫자가 아님: 제 쓰는 법을 답하지 않은 처리기
            return "쓰는 법: " + area;
        } catch (RuntimeException ex) {
            return "실패: " + ex;
        }
    }

    // ================= 꺼내기 =================
    /** adb 디버그 인텐트만 받는 입구의 이름 (매니페스트의 activity-alias, 부르려면 shell 만 가진 DUMP 권한이 든다) */
    static final String DOOR = "io.github.gjaku1031.pocketop.PocketopDebug";

    /**
     * 디버그 명령을 읽어도 되는 인텐트인가. 런처 화면(PocketopActivity)은 폰의 다른 앱도 부를 수 있어, DUMP 권한을 단 입구로 온 것만 읽는다.
     * @param component 인텐트가 가리킨 구성 요소의 클래스 이름 (없으면 null)
     * @return 디버그 입구로 왔으면 true
     */
    static boolean door(String component) { return DOOR.equals(component); }

    private static boolean door(Intent i) { return i.getComponent() != null && door(i.getComponent().getClassName()); }

    /**
     * PocketopActivity.onCreate 에서 받은 인텐트를 넘긴다. 디버그 입구로 온 것만 본다.
     *
     * @param i           Activity 를 띄운 인텐트, 없으면 null
     * @param firstCreate 처음 만들어졌으면 true (복원이면 false: 같은 명령을 다시 돌리지 않는다)
     */
    public void created(Intent i, boolean firstCreate) {
        if (i != null && door(i)) created(extras(i), fromHistory(i), firstCreate);
    }

    /**
     * PocketopActivity.onNewIntent 에서 받은 인텐트를 넘긴다.
     *
     * @param i 새로 온 인텐트
     * @return 디버그 명령이었으면 true. false 면(최근 앱 목록에서 다시 연 것 포함) PocketopActivity 가 폰 화면을 시작 페이지로 돌린다
     */
    public boolean newIntent(Intent i) { return door(i) && newIntent(extras(i), fromHistory(i)); }

    /**
     * onCreate: 처음 만들어질 때만. 복원(savedInstanceState 있음)에서 같은 명령을 다시 돌리지 않는다 (예: moon pair).
     * 최근 앱 목록에서 다시 연 것도 건너뛴다: 처음 띄운 인텐트(디버그 extra 포함)가 그대로 다시 온다
     *
     * @param e           인텐트의 extra
     * @param fromHistory 최근 앱 목록에서 다시 연 것이면 true
     * @param firstCreate 처음 만들어졌으면 true
     */
    public void created(Extras e, boolean fromHistory, boolean firstCreate) {
        if (firstCreate && !fromHistory) take(e);
    }

    /**
     * onNewIntent: 최근 앱 목록에서 다시 연 것은 명령으로 보지 않는다.
     *
     * @param e           인텐트의 extra
     * @param fromHistory 최근 앱 목록에서 다시 연 것이면 true
     * @return 디버그 명령이었으면 true
     */
    public boolean newIntent(Extras e, boolean fromHistory) {
        return !fromHistory && take(e);
    }

    private static boolean fromHistory(Intent i) {
        return (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0;
    }

    private static Extras extras(Intent i) {
        return key -> {
            String v = i.getStringExtra(key);
            // 지운다: 화면이 다시 만들어지며 같은 인텐트 객체가 다시 와도 두 번 돌지 않게
            if (v != null) i.removeExtra(key);
            return v;
        };
    }

    /** 명령을 꺼내 지우고 실행을 미룬다. 디버그 명령이 하나라도 있었으면 true (옛 키는 돌리지 않고 옮긴 곳을 답한다) */
    boolean take(Extras e) {
        boolean any = false;
        for (Map.Entry<String, String> old : RETIRED.entrySet()) {
            String value = e.take(old.getKey());
            if (value == null) continue;
            any = true;
            String c = value.trim();
            reply.accept(line(old.getKey(), c.isEmpty() ? "" : c.split("\\s+")[0], "실패: 0.6.0 에서 없앤 키 (돌리지 않음). 옮긴 곳: " + old.getValue()));
        }
        String value = e.take(POCKETOP);
        if (value != null) {
            any = true;
            main.execute(() -> run(value));
        }
        return any;
    }

    // ================= 실행·답 줄 =================
    /** pocketop 명령 하나를 명령 코어로 넘긴다. 답 줄은 끝난 뒤에 남긴다. 닫혀 있으면 그 줄을 돌려준다 (아니면 null) */
    String run(String command) {
        String c = command.trim();
        String word = c.isEmpty() ? "" : c.split("\\s+")[0];
        if (!open.getAsBoolean() || pocketop == null) {
            String line = line(POCKETOP, word, open.getAsBoolean() ? NO_SCREEN : CLOSED);
            reply.accept(line);
            return line;
        }
        pocketop.run(c, a -> reply.accept(line(POCKETOP, word, a)));
        return null;
    }

    private static String line(String key, String word, String answer) { return key + " " + word + " → " + answer; }
}
