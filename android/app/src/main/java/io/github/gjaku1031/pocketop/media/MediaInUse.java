package io.github.gjaku1031.pocketop.media;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 게스트가 폰 카메라·마이크를 지금 쓰는지 (용어 '사용 중'). 폰 화면 머리줄 맨 앞({@code PhoneHeadline})이
 * 보인다. 켜는 쪽이 실제로 장치를 연 동안만 켠다: 마이크는 {@link Mic}, 카메라는 {@code camera} 패키지.
 * <ul>
 * <li>{@link #set(Kind, boolean, String)}: 쓰기 시작·그만. app = 게스트에서 연 프로그램 이름 (예: "chrome", 모르면 null) —
 *     머리줄 '카메라 사용 중 · chrome'.</li>
 * <li>{@link #block}·{@link #unblock}: 막힌 까닭을 그것을 아는 자리마다 켜고 끈다 ({@link BlockReasons}). 장치마다 여럿이 켜질 수 있고,
 *     Snapshot 에는 사용자가 고칠 것부터 하나만 (예: 권한 없음 + 통화 중 → 권한 없음, 권한이 풀리면 통화 중).
 *     쓰는 중인지와 따로다: 막힌 동안에도 무음·검은 화면을 보내며 '사용 중' 이다.</li>
 * <li>{@link #muted(Kind, String)}: 게스트는 쓰는 중인데 사용자가 '무음'·'끄기' 를 골라 폰 장치를 열지 않음 (사용자 12-06 고르기).
 *     초록 점이 뜨지 않으니 '사용 중' 이 아니고, 머리줄은 '마이크 무음 · chrome'·'카메라 꺼짐 · chrome'.</li>
 * <li>{@link #note(Kind, String)}: 고른 장치가 빠져 대신 쓰는 중 (예: '고른 마이크 없음 — 폰 마이크'). null = 고른 장치를 씀.
 *     막힌 까닭과 따로 둔다: 막힘이 풀려도 대신 쓰는 것은 그대로다. 머리줄에서는 까닭 뒤에 붙는다.</li>
 * </ul>
 * 메인 프로세스의 값이다. :wayland({@code GuiService}) 에서 부르면 그 프로세스의 빈 값을 바꿀 뿐 머리줄에 닿지 않는다.
 * 아무 스레드에서나 부른다. 바뀌면 {@link #addObserver} 로 단 것을 바꾼 스레드에서 부른다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class MediaInUse {
    /** 게스트가 여는 폰 장치의 종류. */
    public enum Kind { CAMERA, MIC }

    /**
     * 화면(폰 머리줄)에서 아이콘 하나의 상태 (사용자 12-06: 글 대신 아이콘). LIVE = 켜져 씀(카메라·마이크 아이콘),
     * OFF = 골라서 끔(빗금 아이콘), BLOCKED = 막힘(노란 아이콘, 까닭 글이 뒤에 붙음)
     */
    public enum Tone { LIVE, OFF, BLOCKED }

    /**
     * 아이콘 글리프 (Nerd Font 의 Material Design 아이콘, 앱에 묶인 OpenMonoNerd 글꼴에 있다): 카메라 U+F0100·빗금 U+F05DF,
     * 마이크 U+F036C·빗금 U+F036D. 그 글꼴로 그려야 보인다 ({@code PhoneScreen} 머리줄)
     *
     * @param k   카메라 또는 마이크
     * @param off 빗금 아이콘(골라서 끔)이면 참
     * @return 글리프 한 글자 (UTF-16 둘)
     */
    public static String glyph(Kind k, boolean off) {
        int cp = k == Kind.CAMERA ? (off ? 0xF05DF : 0xF0100) : (off ? 0xF036D : 0xF036C);
        return new String(Character.toChars(cp));
    }

    /** 머리줄의 한 토막: 아이콘들(kinds, 비면 글만)과 그 상태, 뒤에 붙는 글 (연 프로그램 이름·막힌 까닭·대신 씀, 없으면 "") */
    public static final class Item {
        public final List<Kind> kinds;
        public final Tone tone;
        public final String text;

        Item(List<Kind> kinds, Tone tone, String text) {
            this.kinds = kinds;
            this.tone = tone;
            this.text = text == null ? "" : text;
        }

        /**
         * 글로 쓴 이 토막 (로그·디버그 답·폰 관문): 켜짐 '카메라·마이크 사용 중 · chrome', 골라서 끔 '카메라 꺼짐·마이크 무음 · chrome',
         * 막힘·대신 씀은 글 그대로. 화면의 아이콘 꼴({@link #icons})과 같은 토막에서 낸다
         *
         * @return 글 한 줄
         */
        @NotShown("로그·디버그 답·폰 관문")
        public String line() {
            if (kinds.isEmpty() || tone == Tone.BLOCKED) return text;
            boolean cam = kinds.contains(Kind.CAMERA), mic = kinds.contains(Kind.MIC);
            String what = tone == Tone.LIVE ? (cam && mic ? "카메라·마이크 사용 중" : cam ? "카메라 사용 중" : "마이크 사용 중")
                    : (cam && mic ? "카메라 꺼짐·마이크 무음" : cam ? "카메라 꺼짐" : "마이크 무음");
            return text.isEmpty() ? what : what + " · " + text;
        }

        /**
         * 아이콘 글리프들 (kinds 차례)
         *
         * @return 글리프를 이은 글 (빗금 상태면 빗금 아이콘)
         */
        public String icons() {
            StringBuilder b = new StringBuilder();
            for (Kind k : kinds) b.append(glyph(k, tone == Tone.OFF));
            return b.toString();
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Item)) return false;
            Item i = (Item) o;
            return kinds.equals(i.kinds) && tone == i.tone && text.equals(i.text);
        }

        @Override public int hashCode() { return Objects.hash(kinds, tone, text); }

        @Override public String toString() { return kinds + " " + tone + " '" + text + "'"; }
    }

    private static Snapshot now = Snapshot.NONE;
    /** 장치마다 막힘 까닭의 주인. {@code MediaInUse.class} 잠금 */
    private static final BlockReasons cameraReasons = new BlockReasons(), micReasons = new BlockReasons();
    private static final List<Runnable> observers = new CopyOnWriteArrayList<>();

    private MediaInUse() { }

    /**
     * 그 장치를 쓰기 시작(true)·그만(false). app 은 연 프로그램 이름 (모르면 null, 그만일 때는 무시). 같은 값이면 아무 일 없다.
     * 쓰기 시작이면 '무음·꺼짐' 을 지우고, 그만이면 그것도 함께 지운다
     *
     * @param k     장치
     * @param inUse 쓰기 시작이면 참
     * @param app   연 프로그램 이름, 모르면 null
     */
    public static void set(Kind k, boolean inUse, String app) {
        if (!inUse) app = null;
        String a = app;
        update(s -> s.with(k, inUse, false, a, s.blocked(k), s.note(k)));
    }

    /**
     * 이름 없이 ({@link #set(Kind, boolean, String)})
     *
     * @param k     장치
     * @param inUse 쓰기 시작이면 참
     */
    public static void set(Kind k, boolean inUse) { set(k, inUse, null); }

    /**
     * 게스트는 쓰는 중인데 골라서 끔 ('무음'·'끄기'): 폰 장치는 열지 않는다. 그만은 {@link #set(Kind, boolean)} false
     *
     * @param k   장치
     * @param app 연 프로그램 이름, 모르면 null
     */
    public static void muted(Kind k, String app) {
        update(s -> s.with(k, false, true, app, s.blocked(k), s.note(k)));
    }

    /**
     * 그 자리의 막힘 까닭을 켠다 ({@link BlockReasons#set}). 보일 까닭이 그대로면 아무 일 없다
     *
     * @param src  까닭을 켜는 자리 (장치도 이것으로 정해진다)
     * @param g    등급
     * @param text 보일 까닭
     */
    public static void block(BlockReasons.Source src, BlockReasons.Grade g, ShownText text) {
        update(s -> {
            reasons(src.kind).set(src, g, text);
            return withShown(s, src.kind);
        });
    }

    /**
     * 그 자리의 막힘 까닭을 끈다. 다른 자리의 까닭이 남아 있으면 그것이 보인다
     *
     * @param src 까닭을 끄는 자리
     */
    public static void unblock(BlockReasons.Source src) {
        update(s -> {
            reasons(src.kind).clear(src);
            return withShown(s, src.kind);
        });
    }

    private static BlockReasons reasons(Kind k) { return k == Kind.CAMERA ? cameraReasons : micReasons; }

    private static Snapshot withShown(Snapshot s, Kind k) {
        return s.with(k, s.live(k), s.off(k), s.app(k), reasons(k).shown(), s.note(k));
    }

    /**
     * 고른 장치 대신 쓰는 중이라는 알림 한 줄 (null = 고른 장치를 씀). 같은 값이면 아무 일 없다
     *
     * @param k    장치
     * @param text 알림 한 줄, 고른 장치를 쓰면 null
     */
    public static void note(Kind k, ShownText text) {
        update(s -> s.with(k, s.live(k), s.off(k), s.app(k), s.blocked(k), text));
    }

    /**
     * 지금 값 (아무 스레드에서).
     *
     * @return 바뀌지 않는 한 때의 값
     */
    public static synchronized Snapshot now() { return now; }

    /**
     * 값이 바뀔 때 부를 것을 단다. 바꾼 스레드에서 부른다.
     *
     * @param r 부를 것
     */
    public static void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것
     */
    public static void removeObserver(Runnable r) { observers.remove(r); }

    private static void update(java.util.function.UnaryOperator<Snapshot> f) {
        synchronized (MediaInUse.class) {
            Snapshot n = f.apply(now);
            if (n.equals(now)) return;
            now = n;
        }
        for (Runnable r : observers) r.run();
    }

    /** 한 때의 값 (바뀌지 않는다) */
    public static final class Snapshot {
        public static final Snapshot NONE = new Snapshot(false, false, null, null, null, null);
        /** 폰 장치를 열어 쓰는 중 (안드로이드 초록 점) */
        public final boolean camera, mic;
        /** 게스트는 쓰는 중인데 골라서 끔: 카메라 '끄기', 마이크 '무음' */
        public final boolean cameraOff, micOff;
        public final String cameraApp, micApp;
        /** 보일 막힘 까닭 하나 ({@link BlockReasons#shown}), 없으면 null */
        public final ShownText cameraBlocked, micBlocked;
        /** 고른 장치가 빠져 대신 쓰는 중 */
        public final ShownText cameraNote, micNote;

        /**
         * 쓰는 중과 막힌 까닭만 준 값 (골라서 끔·대신 씀은 없음).
         *
         * @param camera        카메라를 열어 쓰는 중
         * @param mic           마이크를 열어 쓰는 중
         * @param cameraApp     카메라를 연 프로그램, 모르면 null
         * @param micApp        마이크를 연 프로그램, 모르면 null
         * @param cameraBlocked 카메라의 막힌 까닭, 없으면 null
         * @param micBlocked    마이크의 막힌 까닭, 없으면 null
         */
        public Snapshot(boolean camera, boolean mic, String cameraApp, String micApp, ShownText cameraBlocked, ShownText micBlocked) {
            this(camera, mic, false, false, cameraApp, micApp, cameraBlocked, micBlocked, null, null);
        }

        /**
         * 모든 칸을 준 값.
         *
         * @param camera        카메라를 열어 쓰는 중
         * @param mic           마이크를 열어 쓰는 중
         * @param cameraOff     게스트는 쓰는데 카메라를 골라서 끔
         * @param micOff        게스트는 쓰는데 마이크를 골라서 무음
         * @param cameraApp     카메라를 연 프로그램, 모르면 null
         * @param micApp        마이크를 연 프로그램, 모르면 null
         * @param cameraBlocked 카메라의 막힌 까닭, 없으면 null
         * @param micBlocked    마이크의 막힌 까닭, 없으면 null
         * @param cameraNote    카메라를 대신 쓰는 알림, 없으면 null
         * @param micNote       마이크를 대신 쓰는 알림, 없으면 null
         */
        public Snapshot(boolean camera, boolean mic, boolean cameraOff, boolean micOff, String cameraApp, String micApp,
                        ShownText cameraBlocked, ShownText micBlocked, ShownText cameraNote, ShownText micNote) {
            this.camera = camera; this.mic = mic;
            this.cameraOff = cameraOff; this.micOff = micOff;
            this.cameraApp = cameraApp; this.micApp = micApp;
            this.cameraBlocked = cameraBlocked; this.micBlocked = micBlocked;
            this.cameraNote = cameraNote; this.micNote = micNote;
        }

        /**
         * 그 장치를 열어 쓰는 중인지.
         *
         * @param k 장치
         * @return 쓰는 중이면 참
         */
        public boolean live(Kind k) { return k == Kind.CAMERA ? camera : mic; }
        /**
         * 그 장치를 골라서 껐는지.
         *
         * @param k 장치
         * @return 끄기·무음이면 참
         */
        public boolean off(Kind k) { return k == Kind.CAMERA ? cameraOff : micOff; }
        /**
         * 그 장치를 연 프로그램.
         *
         * @param k 장치
         * @return 이름, 모르면 null
         */
        public String app(Kind k) { return k == Kind.CAMERA ? cameraApp : micApp; }
        /**
         * 그 장치의 막힌 까닭.
         *
         * @param k 장치
         * @return 까닭, 없으면 null
         */
        public ShownText blocked(Kind k) { return k == Kind.CAMERA ? cameraBlocked : micBlocked; }
        /**
         * 그 장치를 대신 쓰는 알림.
         *
         * @param k 장치
         * @return 알림, 없으면 null
         */
        public ShownText note(Kind k) { return k == Kind.CAMERA ? cameraNote : micNote; }

        /** k 쪽만 바꾼 값 */
        Snapshot with(Kind k, boolean live, boolean off, String app, ShownText blocked, ShownText note) {
            return k == Kind.CAMERA ? new Snapshot(live, mic, off, micOff, app, micApp, blocked, micBlocked, note, micNote)
                    : new Snapshot(camera, live, cameraOff, off, cameraApp, app, cameraBlocked, blocked, cameraNote, note);
        }

        /**
         * 글로 쓴 머리줄 (로그·디버그 답·폰 관문이 읽는다): {@link #items()} 토막마다 {@link Item#line()}. '카메라·마이크 사용 중 · chrome' /
         * '마이크 사용 중 · chrome' / '카메라 사용 중', 그다음 골라서 끈 것 ('카메라 꺼짐 · chrome', '마이크 무음 · chrome'), 막힌 까닭들,
         * 대신 쓰는 알림 (까닭 뒤에 늘). 프로그램 이름은 겹치지 않게 ', ' 로 잇는다
         *
         * @return 토막마다 한 줄 (아무것도 없으면 빈 목록)
         */
        public List<String> lines() {
            List<String> out = new ArrayList<>();
            for (Item i : items()) out.add(i.line());
            return out;
        }

        /**
         * 머리줄 토막 (화면용, {@link #lines()} 와 같은 차례): 쓰는 중(아이콘 + 프로그램 이름), 골라서 끔(빗금 아이콘 + 이름),
         * 막힘(노란 아이콘 + 까닭 — 둘이 같은 까닭이면 아이콘 둘에 글 하나), 대신 씀(글만)
         *
         * @return 토막들 (아무것도 없으면 빈 목록)
         */
        public List<Item> items() {
            List<Item> out = new ArrayList<>();
            item(out, Tone.LIVE, camera, mic, camera ? cameraApp : null, mic ? micApp : null);
            item(out, Tone.OFF, cameraOff, micOff, cameraOff ? cameraApp : null, micOff ? micApp : null);
            if (cameraBlocked != null && cameraBlocked.equals(micBlocked)) {
                out.add(new Item(List.of(Kind.CAMERA, Kind.MIC), Tone.BLOCKED, cameraBlocked.get()));
            } else {
                if (cameraBlocked != null) out.add(new Item(List.of(Kind.CAMERA), Tone.BLOCKED, cameraBlocked.get()));
                if (micBlocked != null) out.add(new Item(List.of(Kind.MIC), Tone.BLOCKED, micBlocked.get()));
            }
            if (cameraNote != null) out.add(new Item(List.of(), Tone.LIVE, cameraNote.get()));
            if (micNote != null) out.add(new Item(List.of(), Tone.LIVE, micNote.get()));
            return out;
        }

        private static void item(List<Item> out, Tone tone, boolean cam, boolean mic, String a, String b) {
            if (!cam && !mic) return;
            List<Kind> ks = new ArrayList<>();
            if (cam) ks.add(Kind.CAMERA);
            if (mic) ks.add(Kind.MIC);
            Set<String> apps = new LinkedHashSet<>();
            if (a != null) apps.add(a);
            if (b != null) apps.add(b);
            out.add(new Item(List.copyOf(ks), tone, String.join(", ", apps)));
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Snapshot)) return false;
            Snapshot s = (Snapshot) o;
            return camera == s.camera && mic == s.mic && cameraOff == s.cameraOff && micOff == s.micOff
                    && Objects.equals(cameraApp, s.cameraApp) && Objects.equals(micApp, s.micApp)
                    && Objects.equals(cameraBlocked, s.cameraBlocked) && Objects.equals(micBlocked, s.micBlocked)
                    && Objects.equals(cameraNote, s.cameraNote) && Objects.equals(micNote, s.micNote);
        }

        @Override public int hashCode() {
            return Objects.hash(camera, mic, cameraOff, micOff, cameraApp, micApp, cameraBlocked, micBlocked, cameraNote, micNote);
        }
    }
}
