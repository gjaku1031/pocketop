package io.github.gjaku1031.pocketop.moonlight;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 가짜 스트림 엔진 겸 저장소: {@link MoonlightStream} 이 시킨 일을 순서대로 적어 두고, 결과 콜백은 테스트가 손으로 부른다.
 * 진짜({@link AndroidStreamEngine})는 폰과 스트림 PC 가 있어야 돈다.
 */
public final class FakeStreamEngine implements MoonlightStream.Engine, MoonlightStream.Store {
    public final List<String> log = new ArrayList<>();
    /** 마지막 connect 의 소식 받는 곳과 설정 */
    public MoonlightStream.Events events;
    public StreamSettings settings;
    /** 마지막 pair 의 결과 받는 곳 */
    public MoonlightStream.PairResult pairResult;
    public MoonlightStream.QuitResult quitResult;
    /** 지금 엔진이 아는 Surface 와 함께 받은 모니터 주사율 */
    public Object surface;
    public float surfaceHz;
    /**
     * 모니터의 도는 주사율 (#408): 진짜 module 에 기준 화면·모드·박자를 가짜로 넣는다. 처음엔 60Hz 모드 모니터(대체 주사율 없음),
     * 기준 화면은 폰 (박자 모름). {@code new MoonlightStream(engine, engine, engine.refresh.rate)}
     */
    public final io.github.gjaku1031.pocketop.pacesetter.FakeRefresh refresh = new io.github.gjaku1031.pocketop.pacesetter.FakeRefresh().display(60f);

    public StreamPc pc;
    public final Map<String, String> values = new HashMap<>();

    public static StreamPc pc(String name, String address) {
        return new StreamPc(address, StreamPc.DEFAULT_HTTP_PORT, 47984, name, "uuid-" + name, new byte[]{1, 2, 3});
    }

    @Override public void pair(StreamPc.Endpoint e, String pin, MoonlightStream.PairResult result) {
        log.add("pair " + e.address + ":" + e.port + " " + pin);
        pairResult = result;
    }

    @Override public void cancelPair() { log.add("cancel pair"); }

    @Override public void connect(StreamPc target, StreamSettings s, MoonlightStream.Events ev) {
        log.add("connect " + target.name);
        events = ev;
        settings = s;
    }

    @Override public void disconnect() { log.add("disconnect"); }

    @Override public void setSurface(Object s, float refreshHz) {
        log.add(s == null ? "surface none" : "surface " + s);
        surface = s;
        surfaceHz = refreshHz;
    }

    @Override public void quit(StreamPc target, MoonlightStream.QuitResult result) {
        log.add("quit " + target.name);
        quitResult = result;
    }

    @Override public String stats() { return "가짜 통계"; }

    /** 엔진에 남아 있는 마지막 1초의 수 */
    public StreamUsage usage = new StreamUsage(60, 0, 4, 2.8f, 18);
    @Override public StreamUsage usage() { return usage; }

    @Override public void sendClipboard(String text, Runnable delivered) { log.add("clipboard " + text); delivered.run(); }

    /** 마지막 pullClipboard 의 결과 받는 곳 (#394) */
    public MoonlightStream.PcClipboard pcClipboard;
    @Override public void pullClipboard(MoonlightStream.PcClipboard to) {
        log.add("pull clipboard");
        pcClipboard = to;
    }

    @Override public String producerThrottling(Boolean on) { return "throttle " + on; }

    @Override public String frames() { return "가짜 프레임 흐름"; }

    /** log 에서 PC 로 보낸 입력을 뺀 것: 붙고 끊는 순서만 보는 테스트가 쓴다 */
    public List<String> connectionLog() {
        List<String> out = new ArrayList<>();
        for (String l : log) if (!l.matches("(key|vk|pos|move|button|scroll) .*")) out.add(l);
        return out;
    }

    // ----- 입력 (#85): PC 로 보낸 것을 적는다. ↓ 누름 ↑ 뗌 -----
    /** 상류 표에 없어 PC 로 못 보내는 안드로이드 키 (진짜는 KeyboardTranslator 가 0 을 준다) */
    public final Set<Integer> untranslatable = new HashSet<>();

    @Override public boolean sendKey(int keyCode, int scanCode, int deviceId, boolean down, int modifiers) {
        if (untranslatable.contains(keyCode)) return false;
        log.add("key " + keyCode + (down ? " ↓" : " ↑") + (modifiers == 0 ? "" : " mod=" + modifiers));
        keyDevices.add(keyCode + (down ? " ↓" : " ↑") + " scan=" + scanCode + " device=" + deviceId);
        return true;
    }

    /** sendKey 가 받은 스캔코드·장치 번호 (log 와 같은 순서). 진짜는 이 둘로 PC 키를 고른다: 누를 때와 뗄 때가 같아야 한다 */
    public final List<String> keyDevices = new ArrayList<>();

    @Override public void sendVk(int vk, boolean down, int modifiers) {
        log.add("vk " + Integer.toHexString(vk).toUpperCase(Locale.ROOT) + (down ? " ↓" : " ↑") + (modifiers == 0 ? "" : " mod=" + modifiers));
        // Apollo 의 단축키: Ctrl+Alt+Shift 가 눌린 채 N 이 눌리면 display_cursor 를 뒤집는다. 다시 찍기 전까지 영상은 그대로다
        if (vk == StreamInput.VK_N && down && modifiers == (StreamInput.MOD_CTRL | StreamInput.MOD_ALT | StreamInput.MOD_SHIFT)) pcCursorShown = !pcCursorShown;
    }

    @Override public void sendMousePosition(int x, int y, int width, int height) {
        log.add("pos " + x + "," + y + " / " + width + "x" + height);
        // PC 커서가 움직였으면 PC 가 새 프레임을 찍는다 (같은 자리면 움직임이 없어 찍지 않는다)
        if (x != pointerX || y != pointerY) { pointerX = x; pointerY = y; capture(); }
    }
    @Override public void sendMouseMove(int dx, int dy) { log.add("move " + dx + "," + dy); }
    @Override public void sendMouseButton(int button, boolean down) { log.add("button " + button + (down ? " ↓" : " ↑")); }
    @Override public void sendScroll(int vertical, int horizontal) { log.add("scroll " + vertical + "," + horizontal); }

    // ----- PC 커서 확인 (#281): 스트림 PC 의 화면을 흉내 낸다 -----
    /** Apollo 의 display_cursor (Apollo 가 뜨면 켬) */
    public boolean pcCursorShown = true;
    /** PC 쪽 프로그램이 커서를 숨겼다 (게임 등): display_cursor 와 상관없이 영상에 커서가 없다 */
    public boolean appHidesCursor;
    /** PC 가 커서를 화면에 직접 그린다 (#234 창 끌기): display_cursor 와 상관없이 영상에 커서가 있다 */
    public boolean softwareCursor;
    /** 화면이 프레임마다 바뀐다 (영상 재생 등) */
    public boolean busyScreen;
    /** 영상을 읽지 못한다 (PixelCopy 실패) */
    public boolean unreadable;
    /** 망이 멈췄다: 새 프레임이 오지 않는다 */
    public boolean stalled;
    /** PC 커서 자리 (기준 크기 좌표, 마지막으로 보낸 절대 좌표) */
    public int pointerX = -1, pointerY = -1;
    /** PC 가 찍어 보낸 프레임: {커서가 있나 0/1, 커서 x, 커서 y, 화면 번호, 찍은 시각} */
    private final List<long[]> frames = new ArrayList<>();
    /** 찍은 뒤 디코더에 들어가기까지, 화면에 나오기까지 (스트림 지연) */
    public static final long QUEUED_NS = 40_000_000L, LATENCY_NS = 50_000_000L;
    /** 화면이 그대로여도 PC 는 이 간격으로 마지막 장을 다시 보낸다 (Apollo 의 최소 fps ≈6) */
    public static final long REPEAT_NS = 166_000_000L;
    private int screenNo;
    /** 지금 시각 (ns) */
    public long now = 1_000_000_000L;
    /** 미뤄 둔 일: {시각, 순번} → 일 */
    private final java.util.TreeMap<long[], Runnable> pending = new java.util.TreeMap<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
    private long seq;
    public final List<String> notes = new ArrayList<>();

    /** PC 가 지금 화면을 한 장 찍는다 (커서를 합칠지는 지금 display_cursor 로) */
    public void capture() {
        if (stalled) return;
        boolean cursor = softwareCursor || (pcCursorShown && !appHidesCursor);
        if (busyScreen) screenNo++;
        frames.add(new long[]{cursor ? 1 : 0, pointerX, pointerY, screenNo, now});
    }

    /** 다시 찍지 않고 마지막 장을 다시 보낸다 (내용은 그대로, 시각만 새로) */
    private void repeat() {
        if (stalled || frames.isEmpty()) return;
        long[] last = frames.get(frames.size() - 1).clone();
        last[4] = now;
        frames.add(last);
    }

    /** 화면에 나와 있는 가장 새 프레임. 없으면 null */
    private long[] shownFrame() {
        long[] f = null;
        for (long[] x : frames) if (x[4] + LATENCY_NS <= now) f = x;
        return f;
    }

    @Override public void peek(int x, int y, int w, int h, int refW, int refH, long afterMs, java.util.function.Consumer<MoonlightStream.Peek> done) {
        later(afterMs, () -> {
            long[] f = shownFrame();
            if (unreadable || f == null) { done.accept(null); return; }
            int[] px = new int[w * h];
            for (int r = 0; r < h; r++) for (int c = 0; c < w; c++) px[r * w + c] = background(x + c, y + r, (int) f[3]);
            if (f[0] == 1) drawArrow(px, w, h, (int) f[1] - x, (int) f[2] - y);
            done.accept(new MoonlightStream.Peek(px, w, h, f[4] + QUEUED_NS));
        });
    }

    /** 바탕: 줄무늬 있는 회색. 화면이 바쁘면(화면 번호가 0 이 아니면) 프레임마다 다른 얼룩 (영상 재생 흉내) */
    private static int background(int x, int y, int screen) {
        int v = 0x70 + ((x / 7 + y / 5) % 3) * 8;
        if (screen != 0) v = 0x20 + (((x / 4) * 73856093 ^ (y / 4) * 19349663 ^ screen * 83492791) >>> 8) % 0xc0;
        return 0xff000000 | (v << 16) | (v << 8) | v;
    }

    /** Windows 기본 화살표 흉내: 끝(tx, ty)에서 오른쪽 아래로 12×19, 검은 테두리에 흰 속 */
    static void drawArrow(int[] px, int w, int h, int tx, int ty) {
        for (int r = 0; r < 19; r++) {
            for (int c = 0; c <= Math.min(r, 11); c++) {
                int x = tx + c, y = ty + r;
                if (x < 0 || y < 0 || x >= w || y >= h) continue;
                boolean edge = c == 0 || c == Math.min(r, 11) || r == 18;
                px[y * w + x] = edge ? 0xff000000 : 0xffffffff;
            }
        }
    }

    @Override public void later(long ms, Runnable r) { pending.put(new long[]{now + ms * 1_000_000L, seq++}, r); }

    /** 폰을 깨워 두라고 한 시간 (ms). 0 이면 잠들어도 된다 */
    public long awakeMs;
    @Override public void stayAwake(long ms) { awakeMs = ms; }

    @Override public long nowNs() { return now; }

    /** 모바일 데이터 켬/끔 (#305). null = 모름 */
    public Boolean mobileData = true;
    @Override public Boolean mobileDataOn() { return mobileData; }
    /** 깊은 잠에도 흐르는 시계: 가짜에서는 nowNs 와 같이 간다 (0 에서 시작하지 않게 1000초를 더한다) */
    @Override public long elapsedMs() { return 1_000_000 + now / 1_000_000L; }

    @Override public void log(String line) { notes.add(line); }

    /** ms 동안 시간을 4ms 씩 보내며 그 사이의 미뤄 둔 일을 차례로 한다. 그동안 PC 는 화면이 바쁘면 16ms 마다 찍고, 아니면 마지막 장을 다시 보낸다 */
    public void run(long ms) {
        long end = now + ms * 1_000_000L;
        while (now < end) {
            now = Math.min(end, now + 4_000_000L);
            long last = frames.isEmpty() ? Long.MIN_VALUE / 2 : frames.get(frames.size() - 1)[4];
            if (busyScreen && now - last >= 16_000_000L) capture();
            else if (now - last >= REPEAT_NS) repeat();
            while (!pending.isEmpty() && pending.firstKey()[0] <= now) pending.pollFirstEntry().getValue().run();
        }
    }

    /** 마지막 확인 결과 줄 ("PC 커서 확인: …"). 없으면 null */
    public String lastCheck() {
        for (int i = notes.size() - 1; i >= 0; i--) if (notes.get(i).startsWith("PC 커서 확인")) return notes.get(i);
        return null;
    }

    @Override public StreamPc lastPc() { return pc; }
    @Override public void savePc(StreamPc p) { pc = p; }
    @Override public void removePc(String uuid) { if (pc != null && pc.uuid.equals(uuid)) pc = null; }
    @Override public String setting(String key) { return values.get(key); }
    @Override public void setSetting(String key, String value) {
        if (value == null) values.remove(key);
        else values.put(key, value);
    }
}
