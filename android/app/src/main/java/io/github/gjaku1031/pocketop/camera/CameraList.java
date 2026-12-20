package io.github.gjaku1031.pocketop.camera;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 카메라 고르기 (사용자 12-06): Camera2 가 여는 카메라 목록과 이름, 고른 것의 기억, 지금 쓸 카메라 셈.
 * <ul>
 * <li>목록: 전면, 후면, 따로 열리는 후면 렌즈('후면 초광각', '후면 망원 3배'), USB 카메라, 맨 끝에 '끄기'.</li>
 * <li>기억: 종류와 이름의 열쇠 ("front"·"back"·"back:ultrawide"·"back:tele3"·"usb"·"off"). Camera2 id 는 USB 를 다시 꽂으면 바뀐다.
 *     설정 {@code PocketopSettings.CAMERA_FACING} (키 이름은 고르기 전 그대로, 값 front·back 은 뜻도 같다).</li>
 * <li>렌즈 이름은 35mm 환산 초점거리를 그 쪽 주 카메라(가장 작은 id)와 견준다: {@value #WIDE_RATIO} 배보다 짧으면 초광각,
 *     {@value #TELE_RATIO} 배보다 길면 '망원 N배', 그 사이는 '후면 2' 처럼 번호.</li>
 * <li>고른 카메라가 빠져 있으면(USB 를 뽑음) 전면을 쓰고 {@link Pick#fallback} (머리줄 '고른 카메라 없음 — 전면 카메라').
 *     다시 붙으면 같은 열쇠로 다시 맞는다.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험): 카메라는 {@link Cam} 으로 받는다.
 */
public final class CameraList {
    private CameraList() { }

    public static final String FRONT = "front", BACK = "back", USB = "usb", OFF = "off";
    public static final ShownText FALLBACK_NOTE = ShownText.of(R.string.note_camera);
    /** CameraCharacteristics.LENS_FACING_* 와 같은 값 */
    static final int FACING_FRONT = 0, FACING_BACK = 1, FACING_EXTERNAL = 2;
    static final double WIDE_RATIO = 0.75, TELE_RATIO = 1.5;

    /** Camera2 카메라 하나: id, 향함(LENS_FACING), 35mm 환산 초점거리(모르면 0) */
    public static final class Cam {
        public final String id;
        public final int facing;
        public final double focal35;
        /**
         * 카메라 하나.
         *
         * @param id      Camera2 카메라 id
         * @param facing  LENS_FACING (전면·후면·외부)
         * @param focal35 35mm 환산 초점거리 (모르면 0)
         */
        public Cam(String id, int facing, double focal35) { this.id = id; this.facing = facing; this.focal35 = focal35; }
    }

    /** 목록 한 줄. 끄기 줄은 cam 이 null */
    public static final class Entry {
        public final String key, label;
        public final Cam cam;
        Entry(String key, String label, Cam cam) { this.key = key; this.label = label; this.cam = cam; }
        /**
         * 전면 카메라 줄인지.
         *
         * @return 전면이면 참 (끄기 줄은 거짓)
         */
        public boolean front() { return cam != null && cam.facing == FACING_FRONT; }
        /**
         * USB 같은 외부 카메라 줄인지.
         *
         * @return 외부면 참
         */
        public boolean external() { return cam != null && cam.facing == FACING_EXTERNAL; }
    }

    /** 지금 쓸 것: 끄기, 또는 카메라 (null = 열 카메라가 하나도 없음). fallback = 고른 카메라가 없어 전면으로 */
    public static final class Pick {
        public final boolean off, fallback;
        public final Entry entry;
        Pick(boolean off, boolean fallback, Entry entry) { this.off = off; this.fallback = fallback; this.entry = entry; }
        /**
         * 열 카메라의 id.
         *
         * @return Camera2 id, 끄기이거나 열 카메라가 없으면 null
         */
        public String id() { return entry == null || entry.cam == null ? null : entry.cam.id; }
    }

    /**
     * 고를 목록: 전면들, 후면들, USB 들, 맨 끝 '끄기'
     *
     * @param cams 이 폰이 여는 카메라들
     * @return 고를 목록 (같은 향함은 주 카메라 먼저, 초광각·망원은 초점거리로 이름 붙임)
     */
    public static List<Entry> list(List<Cam> cams) {
        List<Entry> out = new ArrayList<>();
        side(out, cams, FACING_FRONT, FRONT);
        side(out, cams, FACING_BACK, BACK);
        int n = 0;
        for (Cam c : sorted(cams, FACING_EXTERNAL)) {
            n++;
            out.add(new Entry(n == 1 ? USB : USB + ":" + n, Texts.get(R.string.camera_usb) + (n == 1 ? "" : " " + n), c));
        }
        out.add(new Entry(OFF, Texts.get(R.string.camera_off), null));
        return out;
    }

    private static void side(List<Entry> out, List<Cam> cams, int facing, String key) {
        boolean front = facing == FACING_FRONT;
        String label = Texts.get(front ? R.string.camera_front : R.string.camera_back);
        List<Cam> cs = sorted(cams, facing);
        if (cs.isEmpty()) return;
        Cam main = cs.get(0);
        out.add(new Entry(key, label, main));
        Set<String> seen = new HashSet<>();
        seen.add(key);
        int other = 1;
        for (Cam c : cs.subList(1, cs.size())) {
            double r = main.focal35 > 0 && c.focal35 > 0 ? c.focal35 / main.focal35 : 1;
            String k, l;
            if (r < WIDE_RATIO) { k = key + ":ultrawide"; l = Texts.get(front ? R.string.camera_front_wide : R.string.camera_back_wide); }
            else if (r > TELE_RATIO) {
                long x = Math.round(r);
                k = key + ":tele" + x; l = Texts.get(front ? R.string.camera_front_tele : R.string.camera_back_tele, x);
            } else { other++; k = key + ":" + other; l = label + " " + other; }
            // 같은 이름이 둘이면(초광각 둘 등) 뒤의 것에 번호
            String k0 = k, l0 = l;
            for (int i = 2; !seen.add(k); i++) { k = k0 + i; l = l0 + " " + i; }
            out.add(new Entry(k.toLowerCase(Locale.ROOT), l, c));
        }
    }

    /** 그 향함의 카메라를 id 순서로 (숫자 id 는 숫자로) */
    private static List<Cam> sorted(List<Cam> cams, int facing) {
        List<Cam> out = new ArrayList<>();
        for (Cam c : cams) if (c.facing == facing) out.add(c);
        out.sort(Comparator.comparingLong((Cam c) -> c.id.matches("\\d{1,9}") ? Long.parseLong(c.id) : Long.MAX_VALUE).thenComparing(c -> c.id));
        return out;
    }

    /**
     * 고른 열쇠(null·빈 글 = 전면)로 지금 쓸 것. 고른 카메라가 없으면 전면, 전면도 없으면 목록의 첫 카메라
     *
     * @param choice 설정에 저장된 열쇠
     * @param list   {@link #list} 의 목록
     * @return 지금 쓸 것
     */
    public static Pick resolve(String choice, List<Entry> list) {
        if (OFF.equals(choice)) return new Pick(true, false, find(list, OFF));
        String want = choice == null || choice.isEmpty() ? FRONT : choice;
        Entry e = find(list, want);
        if (e != null) return new Pick(false, false, e);
        Entry f = find(list, FRONT);
        if (f == null) for (Entry x : list) if (x.cam != null) { f = x; break; }
        // 고른 것이 없으면 늘 대신 쓰는 것이다 (전면을 골랐는데 전면이 없는 폰이면 첫 카메라). 쓸 것도 없으면 알릴 대신 씀도 없다
        return new Pick(false, f != null, f);
    }

    /**
     * 열쇠의 보일 이름 (목록에 없어도: 고른 것이 빠졌을 때 부제)
     *
     * @param key  열쇠 (null·빈 글이면 전면)
     * @param list {@link #list} 의 목록
     * @return 보일 이름 (지금 앱 언어)
     */
    public static String label(String key, List<Entry> list) {
        Entry e = find(list, key);
        if (e != null) return e.label;
        if (key == null || key.isEmpty() || key.equals(FRONT)) return Texts.get(R.string.camera_front);
        if (key.equals(OFF)) return Texts.get(R.string.camera_off);
        if (key.equals(BACK)) return Texts.get(R.string.camera_back);
        if (key.startsWith(USB)) return Texts.get(R.string.camera_usb);
        if (key.startsWith(BACK + ":ultrawide")) return Texts.get(R.string.camera_back_wide);
        if (key.startsWith(BACK + ":tele")) return Texts.get(R.string.camera_back_tele_any);
        return key;
    }

    private static Entry find(List<Entry> list, String key) {
        for (Entry e : list) if (e.key.equals(key)) return e;
        return null;
    }
}
