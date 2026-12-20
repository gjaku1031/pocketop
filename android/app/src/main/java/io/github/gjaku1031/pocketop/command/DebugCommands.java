package io.github.gjaku1031.pocketop.command;

import android.content.Intent;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 디버그 명령 (docs/DEBUGGING.md "앱 디버그 인텐트"): {@code am start -n io.github.gjaku1031.pocketop/.PocketopDebug --es gui|guicmd|moon|web|font|mouse|pocketop|race|ext "<명령>"}.
 * 인텐트에서 명령을 꺼내 지우고, 실행하고, 답 한 줄을 남긴다 (logcat 태그 Pocketop, {@code <키> <첫 낱말> → <답>}).
 * <p>
 * PocketopActivity 의 두 진입점은 넘기기만 한다: Pocketop 이 떠 있지 않을 때 보낸 인텐트는 onCreate 로, 떠 있으면 onNewIntent 로 온다.
 * 예전에는 onCreate 가 moon 만 받아 gui 가 버려졌다 (#158). 실행은 메인 스레드에 미룬다: onCreate 가 세션에 붙고
 * 모니터 화면을 띄우고 Activity 가 앞에 나온 뒤에 돈다. 컴포지터가 있어야 하는 명령(guicmd, pace)은 GuiClient 가 연결될 때까지 쥔다.
 * <p>
 * 낱말 → 처리기 등록표 (#483): 여기는 꺼내기·{@code ;} 나누기·관문·답 줄만 하고, 명령의 해석과 실행은 각 주인이 붙인 처리기
 * ({@link DebugWords} 의 해석 + 주인의 일)가 한다. 붙이는 곳은 PocketopActivity({@code PocketopDebugWords})와 폰 화면({@code PhoneScreen#attachDebug}).
 * gui 낱말은 {@link #GUI_WORDS} 에 늘 있다: 주인이 떨어져 있으면 '모르는 명령' 이 아니라 '폰 화면 없음' 같은 주인 없음 답이다.
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class DebugCommands {
    public static final String GUICMD = "guicmd", MOON = "moon", GUI = "gui", WEB = "web", FONT = "font", MOUSE = "mouse", POCKETOP = "pocketop", RACE = "race";
    /** 한 인텐트에 여럿이 오면 이 순서로 */
    public static final String[] KEYS = {GUICMD, MOON, GUI, WEB, FONT, MOUSE, POCKETOP, RACE};
    /** 끝나야 답하는 키 (명령 코어·연결 순간 경주: 뒷 스레드에서 돌고 끝나면 답) */
    private static final String[] LATER_KEYS = {POCKETOP, RACE};
    /** 닫혀 있을 때의 답 (모든 키, #231, #28) */
    static final String CLOSED = "실패: 디버그 인텐트는 설정의 개발자 옵션을 켜야 받음 (무시)";
    /** 주인 없음 답: 폰 화면의 낱말 (usage·headline·toast·page·monitor·notice·widget, 폰 화면이 떨어진 뒤) */
    static final String NO_POCKETOP = "폰 화면 없음";
    /**
     * 주인 없음 답: PocketopActivity 가 붙이는 키·낱말의 기본값. 운영에서는 닿지 않는다 (onCreate 가 명령을 꺼내기 전에 붙이고 떼지 않는다):
     * 시험과 붙이기 전의 기본값이다
     */
    static final String NO_SCREEN = "Pocketop 화면 없음";

    /**
     * gui 낱말과 주인이 없을 때의 답. 순서 = '모르는 명령' 줄의 순서 (tools/debug·docs/DEBUGGING.md 가 읽는다: 바꾸지 않는다).
     * 새 낱말은 여기 한 줄을 더하고 주인이 {@link #attach} 한다
     */
    static final Map<String, String> GUI_WORDS = new LinkedHashMap<>();
    static {
        for (String w : new String[]{"app", "quit", "pocketopquit", "wireless", "pace", "guest", "guide", "move", "click", "rclick",
                "key", "combo", "mouse"}) GUI_WORDS.put(w, NO_SCREEN);
        for (String w : new String[]{"usage", "headline", "toast"}) GUI_WORDS.put(w, NO_POCKETOP);
        GUI_WORDS.put("mic", NO_SCREEN);
        GUI_WORDS.put("page", NO_POCKETOP);
        GUI_WORDS.put("capture", NO_SCREEN);
        GUI_WORDS.put("monitor", NO_POCKETOP);
        for (String w : new String[]{"clip", "camera"}) GUI_WORDS.put(w, NO_SCREEN);
        GUI_WORDS.put("notice", NO_POCKETOP);
        GUI_WORDS.put("keyboard", NO_SCREEN);
        GUI_WORDS.put("files", NO_SCREEN);
        GUI_WORDS.put("shellinput", NO_SCREEN);
        GUI_WORDS.put("widget", NO_POCKETOP);
        GUI_WORDS.put("crash", NO_SCREEN);
    }

    /** 처리기 하나: 받은 글을 해석해 일을 하고 답 한 줄. gui 낱말은 낱말 뒤 글, 키는 명령 전체 (앞뒤 공백 없음) */
    public interface Word { String run(String rest); }

    /** 끝나야 답하는 처리기 (pocketop·race·ext): 뒷 스레드에서 돌고 끝나면 answer 에 답 */
    public interface Later { void run(String command, Consumer<String> answer); }

    /** 인텐트의 문자열 extra 를 꺼내며 지운다 (진짜는 Intent, 시험은 Map) */
    interface Extras { String take(String key); }

    private final Executor main;
    private final Consumer<String> reply;
    private final BooleanSupplier open;
    private final Map<String, Word> words = new HashMap<>(), keys = new HashMap<>();
    private final Map<String, Later> laters = new HashMap<>();

    /**
     * @param main 메인 스레드에서 다음 차례에 돌리기
     * @param reply 답 한 줄 남기기 (운영: logcat 태그 Pocketop)
     * @param open 개발자 옵션이 켜졌는가 (ADR-0039). 디버그 명령은 칸을 열고 누르고 글자를 치므로 아무 때나 받지 않는다.
     *                   보내는 쪽은 DUMP 권한을 단 입구({@link #DOOR})로 가려 폰의 다른 앱은 막는다
     */
    public DebugCommands(Executor main, Consumer<String> reply, BooleanSupplier open) {
        this.main = main;
        this.reply = reply;
        this.open = open;
    }

    // ================= 등록표 =================
    /** gui 낱말의 처리기를 붙인다 (있던 것은 바꾼다). 낱말은 {@link #GUI_WORDS} 에 있어야 한다 */
    public void attach(String word, Word h) {
        if (!GUI_WORDS.containsKey(word)) throw new IllegalArgumentException("gui 낱말 목록에 없음: " + word);
        words.put(word, h);
    }

    /** gui 낱말의 처리기를 뗀다: 낱말은 남고 주인 없음으로 답한다 */
    public void detach(String word) { words.remove(word); }

    /** 명령 전체를 받는 키(guicmd·moon·web·font·mouse)의 처리기를 붙인다. gui 는 낱말마다 {@link #attach} */
    public void key(String key, Word h) {
        if (key.equals(GUI) || isLater(key) || !java.util.Arrays.asList(KEYS).contains(key)) throw new IllegalArgumentException("명령 전체를 받는 키가 아님: " + key);
        keys.put(key, h);
    }

    /** 끝나야 답하는 키(pocketop·race·ext)의 처리기를 붙인다 */
    public void keyLater(String key, Later h) {
        if (!isLater(key)) throw new IllegalArgumentException("늦게 답하는 키가 아님: " + key);
        laters.put(key, h);
    }

    private static boolean isLater(String key) { return java.util.Arrays.asList(LATER_KEYS).contains(key); }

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

    /** onCreate 에서 */
    public void created(Intent i, boolean firstCreate) {
        if (i != null && door(i)) created(extras(i), fromHistory(i), firstCreate);
    }

    /** onNewIntent 에서. 디버그 명령이었으면 true: 아니면(최근 앱 목록에서 다시 연 것 포함) PocketopActivity 가 폰 화면을 시작 페이지로 (#102) */
    public boolean newIntent(Intent i) { return door(i) && newIntent(extras(i), fromHistory(i)); }

    /**
     * onCreate: 처음 만들어질 때만. 복원(savedInstanceState 있음)에서 같은 명령을 다시 돌리지 않는다 (예: moon pair).
     * 최근 앱 목록에서 다시 연 것도 건너뛴다: 처음 띄운 인텐트(디버그 extra 포함)가 그대로 다시 온다
     */
    public void created(Extras e, boolean fromHistory, boolean firstCreate) {
        if (firstCreate && !fromHistory) take(e);
    }

    /** onNewIntent: 최근 앱 목록에서 다시 연 것은 명령으로 보지 않는다. 디버그 명령이었으면 true */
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

    /** 명령을 꺼내 지우고 실행을 미룬다. 디버그 명령이 하나라도 있었으면 true */
    boolean take(Extras e) {
        boolean any = false;
        for (String key : KEYS) {
            String value = e.take(key);
            if (value == null) continue;
            any = true;
            // gui 는 ";" 로 여럿을 한 인텐트에 (예: "pace raw 30 8; mouse circle 40"). 인텐트마다 모니터 Surface 가
            // 한 번 내렸다 올라가므로(pace-raw.sh 의 기다림초) 재는 중에 두 번째 인텐트를 보내면 잰 구간이 흔들린다 (#187)
            for (String one : key.equals(GUI) ? value.split(";") : new String[]{value}) {
                if (key.equals(GUI) && one.trim().isEmpty()) continue;
                main.execute(() -> run(key, one));
            }
        }
        return any;
    }

    // ================= 실행·답 줄 =================
    /** 명령 하나를 실행하고 답 한 줄을 남긴다. 그 줄을 돌려준다 (pocketop·race 는 끝난 뒤에 남기므로 null) */
    String run(String key, String command) {
        String c = command.trim();
        String word = c.isEmpty() ? "" : c.split("\\s+")[0];
        boolean opened = open.getAsBoolean();
        if (opened && laters.containsKey(key)) {
            laters.get(key).run(c, a -> reply.accept(line(key, word, a)));
            return null;
        }
        String answer;
        try {
            if (!opened) answer = CLOSED;
            else if (key.equals(GUI)) answer = gui(c, word);
            else if (keys.containsKey(key)) answer = keys.get(key).run(c);
            else answer = java.util.Arrays.asList(KEYS).contains(key) ? NO_SCREEN : "모르는 키: " + key;
        } catch (RuntimeException ex) {
            answer = "실패: " + ex;
        }
        String line = line(key, word, answer);
        reply.accept(line);
        return line;
    }

    private static String line(String key, String word, String answer) { return key + " " + word + " → " + answer; }

    /** gui 명령 (docs/DEBUGGING.md): 첫 낱말의 처리기에 낱말 뒤 글을 넘긴다 */
    private String gui(String c, String word) {
        if (!GUI_WORDS.containsKey(word)) return "모르는 명령: " + word + " (" + String.join("·", GUI_WORDS.keySet()) + ")";
        Word h = words.get(word);
        if (h == null) return GUI_WORDS.get(word);
        try {
            return h.run(c.substring(word.length()).trim());
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {   // 숫자가 없거나 숫자가 아님: 제 쓰는 법을 답하지 않은 처리기
            return "쓰는 법: " + word;
        }
    }
}
