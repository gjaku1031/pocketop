package io.github.gjaku1031.pocketop.headline;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestState;
import io.github.gjaku1031.pocketop.guest.InstallCut;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 머리줄 module (ADR-0026): 폰 화면 머리줄 오른쪽에 보일 것을 한 목록으로 만든다. 받는 것은 둘 —
 * 상태({@link State}: 카메라·마이크 사용 중과 주황 '알릴 것'), 잠깐 알림({@link #toast}·{@link #progress}). 알릴 것이 없으면 빈 줄이다
 * (예전 회색 '글자 크기 · 모니터' 글은 없앴다 — 모니터 정보는 설정의 모니터 묶음, 모니터 상태 글은 모니터 상태 창).
 * 화면 그림({@link #parts})과 글({@link #text}: 디버그 {@code gui headline}, 카메라·마이크만은 {@link #media}: 폰 관문이 읽는 '머리줄 [...]')을
 * 같은 목록에서 낸다. 차례: 잠깐 알림 → 카메라·마이크(아이콘) → 알릴 것(급한 것부터). 머리줄이 좁으면 옆으로 흐른다.
 * <p>
 * 프로세스에 하나 ({@code Session.headline}): 화면이 없어도 잠깐 알림은 온 때부터 시계로 센다. 시계와 다시 그리기 예약을 주입받아
 * 안드로이드 없이 시험한다. 아무 스레드에서나 부른다. 바뀌면(알림이 오고 사라짐, 진행 글) {@link #addObserver} 로 단 것을 부른다.
 * 누르면 아무 일 없다 — 할 일이 있으면 어느 화면에서 하는지를 글로 알린다.
 */
public final class PhoneHeadline {
    /**
     * 잠깐 알림의 종류 (부르는 쪽이 정한다). 더 새 알림이 오면 그것으로 바뀌고, 같은 글이 또 와도 그때부터 다시 센다.
     * 수명 동안은 진행 글과 주황 '알릴 것' 보다 앞이다. 진행 글은 열쇠가 있는 다른 길 ({@link #progress})
     */
    public enum Toast {
        /** 결과·안내: {@value #TOAST_MS}ms 회색 */
        INFO,
        /** 실패·경고: {@value #TOAST_MS}ms 주황. 그동안 회색 알림에 밀리지 않는다 (회색은 밑에서 제 수명만큼 기다린다) */
        WARN;

        /**
         * 디버그 {@code debug toast <종류> <글>} 의 종류 이름을 읽는다.
         *
         * @param name info·warn 또는 안내·경고
         * @return 종류, 모르면 null
         */
        @NotShown("디버그 인텐트의 종류 이름")
        public static Toast of(String name) {
            switch (name) {
                case "info": case "안내": return INFO;
                case "warn": case "경고": return WARN;
                default: return null;
            }
        }
    }

    /** 결과·안내와 실패·경고 알림이 보이는 시간 (사용자 12-07) */
    public static final long TOAST_MS = 5_000;

    /** 지금 시각 ms (진짜는 단조 시계) */
    public interface Clock {
        /** @return 지금 시각 (ms, 단조 시계: 차이만 뜻이 있다) */
        long nowMs();
    }

    /** ms 뒤에 다시 그리게 예약 (알림이 사라질 때) */
    public interface Later {
        /**
         * 나중에 한 번 부르게 예약한다.
         *
         * @param ms 기다릴 시간 (ms)
         * @param r  그때 부를 것
         */
        void after(long ms, Runnable r);
    }

    private static final class Shown {
        final Toast kind;
        public final String text;
        final long at;
        Shown(Toast kind, String text, long at) { this.kind = kind; this.text = text; this.at = at; }
        boolean alive(long now) { return now - at < TOAST_MS; }
    }

    private final Clock clock;
    private final Later later;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    /** 주황 알림, 회색 알림 (회색은 주황이 살아 있는 동안 밑에서 기다린다). this 잠금 */
    private Shown orange, gray;
    /** 진행 글: 낸 쪽의 열쇠 → 글. 나중에 바뀐 것이 뒤 (보이는 것). this 잠금 */
    private final java.util.LinkedHashMap<String, String> progress = new java.util.LinkedHashMap<>();

    /**
     * 알림이 없는 머리줄을 만든다.
     *
     * @param clock 지금 시각 (진짜는 단조 시계, 시험은 가짜)
     * @param later 알림이 사라질 때 다시 그리게 예약하는 곳
     */
    public PhoneHeadline(Clock clock, Later later) {
        this.clock = clock;
        this.later = later;
    }

    /**
     * 잠깐 알림 하나를 띄운다 (로그에 남기는 것은 부르는 쪽 몫). 아무 스레드에서나.
     *
     * @param kind 종류: 경고면 앞의 회색 알림을 지운다
     * @param text 보일 글 (사용자 언어)
     */
    public void toast(Toast kind, String text) {
        synchronized (this) {
            long now = clock.nowMs();
            Shown t = new Shown(kind, text, now);
            if (kind == Toast.WARN) { orange = t; gray = null; }
            else gray = t;
        }
        later.after(TOAST_MS, this::changed);
        changed();
    }

    /**
     * 진행 글 (백업 중 등): 낸 쪽이 {@link #progressEnd} 로 끝낼 때까지 회색으로 남는다. 같은 열쇠면 글만 바꾼다.
     * 그 사이 온 잠깐 알림은 앞에 보였다가 수명이 끝나면 진행 글이 다시 보인다. 열쇠가 여럿이면 나중에 바뀐 것
     *
     * @param key  낸 쪽의 열쇠 (끝낼 때 같은 열쇠로)
     * @param text 보일 글 (사용자 언어, null 이 아니어야 한다)
     */
    public void progress(String key, String text) {
        synchronized (this) {
            if (text.equals(progress.get(key))) return;
            progress.remove(key);
            progress.put(key, text);
        }
        changed();
    }

    /**
     * 그 열쇠의 진행 글을 끝낸다 (없으면 아무 일 없다).
     *
     * @param key {@link #progress} 에 준 열쇠
     */
    public void progressEnd(String key) {
        synchronized (this) {
            if (progress.remove(key) == null) return;
        }
        changed();
    }

    /**
     * 머리줄이 바뀔 때(알림이 오고 사라질 때·진행 글) 불릴 것을 단다. 부르는 스레드는 바꾼 쪽의 것이다.
     *
     * @param r 불릴 것
     */
    public void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 뗄 것
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    private void changed() { for (Runnable r : observers) r.run(); }

    /** 지금 맨 앞에 보일 것: 살아 있는 주황 알림, 회색 알림, 마지막 진행 글 차례 (없으면 null) */
    private synchronized Shown toastNow() {
        long now = clock.nowMs();
        Shown t = alive(now);
        if (t != null) return t;
        String last = null;
        for (String p : progress.values()) last = p;
        return last == null ? null : new Shown(Toast.INFO, last, now);
    }

    /** 살아 있는 잠깐 알림: 주황이 회색보다 앞. this 잠금 */
    private Shown alive(long now) {
        if (orange != null && orange.alive(now)) return orange;
        return gray != null && gray.alive(now) ? gray : null;
    }

    /** 잠깐 알림 하나 (모니터 구석에도 같은 것을 보인다) */
    public record Brief(String text, boolean warn) { }

    /**
     * 지금 살아 있는 잠깐 알림 (없으면 null). 머리줄과 달리 진행 글은 넣지 않는다: 끝날 때까지 남는 글이라 잠깐 뜨는 알림이 아니다.
     * 알림이 오고 사라질 때 듣는 쪽({@link #addObserver})이 불린다
     *
     * @return 살아 있는 잠깐 알림, 없으면 null
     */
    public synchronized Brief brief() {
        Shown t = alive(clock.nowMs());
        return t == null ? null : new Brief(t.text, t.kind == Toast.WARN);
    }

    /** 우분투(게스트)가 어디까지 됐는지, 머리줄과 타일에 필요한 만큼만 */
    public enum Guest {
        /** 없음 (설치 전) */
        MISSING,
        /** 이 폰에서는 우분투를 켤 수 없다. 할 수 있는 일이 없어 머리줄에는 적지 않는다. 까닭은 설치 가이드가 말한다 */
        IMPOSSIBLE,
        /** 지금 까는 중: 디스크의 표시만 보면 없거나 끊긴 것과 같다. 진행은 시스템 알림과 설정 › 우분투에 있어 머리줄에는 적지 않는다 */
        INSTALLING,
        /** 1단계를 하다 끊김 */
        INTERRUPTED,
        /** 이 APK 가 새 게스트 판을 들고 옴 */
        REFRESH,
        OK;

        /**
         * 디스크의 게스트 상태와 설치 일에서 머리줄의 단계를 낸다.
         *
         * @param g          디스크의 게스트 상태
         * @param installing 설치 일이 돌고 있다 ({@code GuestInstall.running})
         * @param impossible 이 폰에서는 우분투를 켤 수 없다 ({@code UbuntuSetup.impossible})
         * @return 단계
         */
        public static Guest of(GuestState g, boolean installing, boolean impossible) {
            if (installing && !g.stage1Done()) return INSTALLING;
            if (!g.installed) return impossible ? IMPOSSIBLE : MISSING;
            if (g.stage1Interrupted()) return INTERRUPTED;
            if (g.refreshNeeded()) return REFRESH;
            return OK;
        }

        /**
         * 터미널·데스크탑을 띄울 우분투가 없다: 그 타일은 부제만 바꾸고 눌러도 아무 일 없다.
         *
         * @return 없음·켤 수 없는 폰·설치 중·설치가 끊김이면 true
         */
        public boolean unusable() { return this == MISSING || this == IMPOSSIBLE || this == INSTALLING || this == INTERRUPTED; }
    }

    /** 머리줄이 읽는 값 한 벌 (디버그 {@code debug headline …} 가 가짜로 바꿔 끼운다) */
    public static final class State {
        final boolean commandWaiting;
        /** 게스트 우분투의 상태 (폰 화면 타일의 부제도 읽는다) */
        public final Guest guest;
        final PacesetterStatus pacer;
        /** 모니터가 꽂혔는데 기준 화면이 모니터가 아님 ({@link PacesetterStatus#missesMonitor}) */
        public final boolean pacerMisses;
        /** 키보드 잡기가 꺼짐 ({@code InputCapture.keyboard() == false}): 키가 PC·터미널 대신 안드로이드로 간다 */
        public final boolean keyboardOff;
        /** 문라이트가 와이파이 쉼을 봤다 ({@code MoonlightStream.wifiNapping}, F-36) */
        final boolean wifiNap;
        /** 그때 모바일 데이터가 켜져 있었다: 글의 할 일이 다르다 ({@code MoonlightStream.napMobileData}) */
        final boolean napMobileData;
        /** VPN 앱을 지나는 스트림이 프레임을 자주 잃는다 ({@code MoonlightStream.vpnLosing}) */
        final boolean vpnLoss;
        /** 게스트가 폰 카메라·마이크를 쓰는 중·막힘 ({@code media.MediaInUse}) */
        public final MediaInUse.Snapshot media;
        /** 기준 화면 페어링이 풀렸다 ({@code MonitorPacesetter.pairingLost}): 페어링된 적이 있는데 지금 없다 */
        public final boolean pairingLost;
        /** 멈춰 있는 우분투 설치 ({@code UbuntuSetup.cut}). 없으면 null */
        public final InstallCut cut;

        /**
         * 기본 값 한 벌을 만든다: 나머지(키보드 잡기·와이파이 쉼·VPN·카메라·마이크·페어링 풀림)는 꺼짐. 바꿀 때는 아래의 바꾼 값 메서드로.
         *
         * @param commandWaiting 명령이 폰의 답을 기다린다
         * @param guest          게스트 우분투의 단계
         * @param pacer          기준 화면 일꾼의 상태
         * @param pacerMisses    모니터가 꽂혔는데 기준 화면이 모니터가 아님
         */
        public State(boolean commandWaiting, Guest guest, PacesetterStatus pacer, boolean pacerMisses) {
            this(commandWaiting, guest, pacer, pacerMisses, false, false, false, false, MediaInUse.Snapshot.NONE, false, null);
        }

        private State(boolean commandWaiting, Guest guest, PacesetterStatus pacer, boolean pacerMisses, boolean keyboardOff, boolean wifiNap, boolean napMobileData, boolean vpnLoss,
                      MediaInUse.Snapshot media, boolean pairingLost, InstallCut cut) {
            this.cut = cut;
            this.pairingLost = pairingLost;
            this.commandWaiting = commandWaiting;
            this.guest = guest;
            this.pacer = pacer;
            this.pacerMisses = pacerMisses;
            this.keyboardOff = keyboardOff;
            this.wifiNap = wifiNap;
            this.napMobileData = napMobileData;
            this.vpnLoss = vpnLoss;
            this.media = media;
        }

        /**
         * 키보드 잡기만 바꾼 값.
         *
         * @param off 키보드 잡기가 꺼짐
         * @return 새 값 (이것은 그대로)
         */
        public State keyboardOff(boolean off) { return new State(commandWaiting, guest, pacer, pacerMisses, off, wifiNap, napMobileData, vpnLoss, media, pairingLost, cut); }

        /**
         * 와이파이 쉼만 바꾼 값.
         *
         * @param nap        문라이트가 와이파이 쉼을 봤다
         * @param mobileData 그때 모바일 데이터가 켜져 있었다
         * @return 새 값 (이것은 그대로)
         */
        public State wifiNap(boolean nap, boolean mobileData) { return new State(commandWaiting, guest, pacer, pacerMisses, keyboardOff, nap, mobileData, vpnLoss, media, pairingLost, cut); }

        /**
         * VPN 탓 손실만 바꾼 값.
         *
         * @param loss VPN 앱을 지나는 스트림이 프레임을 자주 잃는다
         * @return 새 값 (이것은 그대로)
         */
        public State vpnLoss(boolean loss) { return new State(commandWaiting, guest, pacer, pacerMisses, keyboardOff, wifiNap, napMobileData, loss, media, pairingLost, cut); }

        /**
         * 카메라·마이크 사용 중만 바꾼 값.
         *
         * @param m 게스트의 카메라·마이크 사용
         * @return 새 값 (이것은 그대로)
         */
        public State media(MediaInUse.Snapshot m) { return new State(commandWaiting, guest, pacer, pacerMisses, keyboardOff, wifiNap, napMobileData, vpnLoss, m, pairingLost, cut); }

        /**
         * 페어링 풀림만 바꾼 값.
         *
         * @param lost 기준 화면 페어링이 풀렸다
         * @return 새 값 (이것은 그대로)
         */
        public State pairingLost(boolean lost) { return new State(commandWaiting, guest, pacer, pacerMisses, keyboardOff, wifiNap, napMobileData, vpnLoss, media, lost, cut); }

        /**
         * 멈춘 설치만 바꾼 값.
         *
         * @param c 멈춰 있는 우분투 설치, 없으면 null
         * @return 새 값 (이것은 그대로)
         */
        public State cut(InstallCut c) { return new State(commandWaiting, guest, pacer, pacerMisses, keyboardOff, wifiNap, napMobileData, vpnLoss, media, pairingLost, c); }

        /**
         * 디버그로 한 경우만 켠 값 (완료 조건: 머리줄 글 각 경우의 스크린샷). 모르는 이름이면 null.
         * claude · keyboard · wifi · wifi2(모바일 데이터가 꺼진 채) · vpn · camera · mic · media(둘 다) · blocked(통화 중) · pacer · ubuntu · cut(저장 공간이 모자라 멈춘 설치) · refresh · all.
         * camera·mic 의 연 프로그램은 'chrome' 으로 둔다
         *
         * @param what 경우의 이름 (위 목록)
         * @return 그 경우만 켠 값, 모르는 이름이면 null
         */
        public static State fake(String what) {
            boolean all = what.equals("all");
            switch (what) {
                case "claude": case "keyboard": case "wifi": case "wifi2": case "vpn": case "camera": case "mic": case "media": case "blocked": case "pacer": case "ubuntu": case "cut": case "refresh": case "all": break;
                default: return null;
            }
            return new State(all || what.equals("claude"),
                    what.equals("ubuntu") || all ? Guest.MISSING : what.equals("cut") ? Guest.INTERRUPTED : what.equals("refresh") ? Guest.REFRESH : Guest.OK,
                    PacesetterStatus.WIRELESS_OFF, all || what.equals("pacer"), all || what.equals("keyboard"), all || what.equals("wifi") || what.equals("wifi2"), !what.equals("wifi2"), all || what.equals("vpn"),
                    fakeMedia(what), false, what.equals("cut") ? new InstallCut(6, 7, ShownText.of(R.string.job_name_base), InstallCut.Why.SPACE) : null);
        }

        @NotShown("디버그로 꾸민 머리줄")
        private static MediaInUse.Snapshot fakeMedia(String what) {
            boolean all = what.equals("all");
            boolean cam = all || what.equals("camera") || what.equals("media"), mic = all || what.equals("mic") || what.equals("media") || what.equals("blocked");
            return new MediaInUse.Snapshot(cam, mic, cam ? "chrome" : null, mic ? "chrome" : null, null,
                    all || what.equals("blocked") ? ShownText.of(R.string.block_mic_call) : null);
        }
    }


    /** 글 토막의 색: 회색(회색 잠깐 알림·진행 글·사이 점), 주황(주황 잠깐 알림·알릴 것) */
    public enum Shade { GRAY, ORANGE }

    /** 화면 머리줄의 한 토막: 글(tone null, shade 색) 또는 카메라·마이크 아이콘 글리프(tone 이 그 상태, 그 글꼴·색으로 그린다) */
    public static final class Part {
        public final String text;
        public final MediaInUse.Tone tone;
        public final Shade shade;

        /**
         * 토막 하나를 만든다.
         *
         * @param text  보일 글 (아이콘 글자일 수 있다)
         * @param tone  아이콘의 색, 글이면 null
         * @param shade 글의 색 갈래
         */
        public Part(String text, MediaInUse.Tone tone, Shade shade) {
            this.text = text;
            this.tone = tone;
            this.shade = shade;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Part)) return false;
            Part p = (Part) o;
            return p.text.equals(text) && p.tone == tone && p.shade == shade;
        }

        @Override public int hashCode() { return (text.hashCode() * 31 + (tone == null ? 0 : tone.hashCode())) * 31 + shade.hashCode(); }

        @Override public String toString() { return tone == null ? (shade == Shade.GRAY ? "(" + text + ")" : text) : "[" + tone + " " + text + "]"; }
    }

    /** 목록 한 칸: 글로 쓴 것, 카메라·마이크면 그 아이콘 토막(아니면 null), 글 색 */
    private static final class Entry {
        public final String text;
        final MediaInUse.Item item;
        public final Shade shade;
        Entry(String text, MediaInUse.Item item, Shade shade) { this.text = text; this.item = item; this.shade = shade; }
    }

    /**
     * 머리줄 한 목록. 차례: 잠깐 알림(수명 동안, 주황 '알릴 것' 보다 앞) → 카메라·마이크 사용 중(막힌 까닭·대신 씀 포함, 알림 뒤에 늘 남는다)
     * → 명령이 폰 답을 기다림 > 키보드 잡기 꺼짐 > 와이파이 쉼 > VPN 탓 손실 > 우분투 없음 > 기준 화면 > 우분투 갱신. 새 업데이트는 넣지 않는다 (사용자 12-02).
     * 키보드 잡기는 지금 친 키가 어디로 가는지라 우분투·기준 화면보다 앞 (꺼진 줄 모르고 문라이트에서 키가 안 된다고 헤맸다).
     * 와이파이 쉼은 지금 보고 있는 영상이 끊기는 까닭이라 그다음. VPN 탓 손실도 같다.
     * 카메라·마이크는 알릴 것 맨 앞 (사용자 12-06): 게스트 앱이 폰 카메라·마이크를 열어 둔 것을 모르고 지나치지 않게 (안드로이드 초록 점과 같은 뜻).
     * 터미널 머신 연결은 알리지 않는다 (단순화). 아무것도 없으면 빈 목록
     */
    private List<Entry> entries(State s) {
        List<Entry> out = new ArrayList<>();
        Shown t = toastNow();
        if (t != null) out.add(new Entry(t.text, null, t.kind == Toast.WARN ? Shade.ORANGE : Shade.GRAY));
        for (MediaInUse.Item i : s.media.items()) out.add(new Entry(i.line(), i, Shade.ORANGE));
        for (String l : others(s)) out.add(new Entry(l, null, Shade.ORANGE));
        return out;
    }

    public static final String SEP = "  ·  ";

    /**
     * 화면에 그릴 머리줄 (한 목록 그대로): 카메라·마이크는 글 대신 아이콘 (사용자 12-06) — 켜짐 = 아이콘 + 연 프로그램,
     * 골라서 끔 = 빗금 아이콘 + 프로그램, 막힘 = 노란 아이콘 + 까닭. 나머지는 글 그대로. 토막 사이는 {@link #SEP}.
     *
     * @param s 머리줄이 읽는 값
     * @return 그릴 토막들, 알릴 것이 없으면 빈 목록
     */
    public List<Part> parts(State s) {
        List<Part> out = new ArrayList<>();
        for (Entry e : entries(s)) {
            if (!out.isEmpty()) out.add(new Part(SEP, null, Shade.GRAY));
            MediaInUse.Item i = e.item;
            if (i == null) { out.add(new Part(e.text, null, e.shade)); continue; }
            if (!i.kinds.isEmpty()) out.add(new Part(i.icons(), i.tone, e.shade));
            if (!i.text.isEmpty()) out.add(new Part(i.kinds.isEmpty() ? i.text : " " + i.text, null, e.shade));
        }
        return out;
    }

    /**
     * 머리줄 전체를 글로 (디버그 {@code gui headline} 의 답, 로그).
     *
     * @param s 머리줄이 읽는 값
     * @return {@link #SEP} 로 이은 글, 아무것도 없으면 null
     */
    public String text(State s) {
        List<String> ts = new ArrayList<>();
        for (Entry e : entries(s)) ts.add(e.text);
        return ts.isEmpty() ? null : String.join(SEP, ts);
    }

    /**
     * 같은 목록에서 카메라·마이크 부분만 글로: ' / ' 로 잇고, 없으면 "없음".
     * 디버그 {@code gui mic}·{@code gui camera} 의 '머리줄 [...]' 을 폰 관문이 읽는다
     *
     * @param s 머리줄이 읽는 값
     * @return 카메라·마이크 글, 없으면 "없음"
     */
    @NotShown("폰 관문이 읽는 디버그 답")
    public String media(State s) {
        List<String> ts = new ArrayList<>();
        for (Entry e : entries(s)) if (e.item != null) ts.add(e.text);
        return ts.isEmpty() ? "없음" : String.join(" / ", ts);
    }

    /**
     * {@link #media(State)} 를 카메라·마이크 상태만으로 (디버그 {@code gui mic}·{@code gui camera} 답: 화면이 없어도).
     *
     * @param m 카메라·마이크 사용
     * @return 카메라·마이크 글, 없으면 "없음"
     */
    public String media(MediaInUse.Snapshot m) {
        return media(new State(false, Guest.OK, PacesetterStatus.APPLIED, false).media(m));
    }

    /**
     * 카메라·마이크 밖의 알림 글들 (급한 차례). 키보드 잡기 꺼짐과 와이파이 쉼은 폰 머리줄에만: 모니터에는 띄우지 않는다 (사용자 12-06).
     * 와이파이 쉼은 마지막으로 본 뒤 1분 남는다 ({@code moonlight.WifiNap.SHOW_MS})
     */
    private static List<String> others(State s) {
        List<String> out = new ArrayList<>();
        if (s.commandWaiting) out.add(Texts.get(R.string.headline_command_waiting));
        if (s.keyboardOff) out.add(Texts.get(R.string.headline_keyboard_off));
        if (s.wifiNap) out.add(Texts.get(s.napMobileData ? R.string.headline_wifi_nap : R.string.headline_wifi_nap_data_off));
        if (s.vpnLoss) out.add(Texts.get(R.string.headline_vpn_loss));
        if (s.guest == Guest.MISSING) out.add(Texts.get(R.string.headline_guest_missing));
        else if (s.guest == Guest.INTERRUPTED) out.add(s.cut != null ? s.cut.headline() : Texts.get(R.string.headline_guest_interrupted));
        if (s.pacerMisses) out.add(pacerLine(s.pacer, s.pairingLost));
        if (s.guest == Guest.REFRESH) out.add(Texts.get(R.string.headline_guest_refresh));
        return out;
    }

    /**
     * 모니터가 꽂혔는데 기준 화면이 모니터가 아닐 때의 한 줄. 페어링된 적이 있는데 풀렸으면(lost) 그것이 곧 까닭이라 앞말 없이 말한다 (풀림:
     * 무선 디버깅이 Pocketop 키를 더는 믿지 않을 때. 폰 알림의 '페어링' 을 누르면 다시 한다). 처음 페어링 전이면 할 일만.
     * 무선 디버깅이 꺼졌으면 그것만 (사용자 12-09): 은행 앱 때문에 타일로 꺼 둘 수 있고, 자동으로 켜지는 않는다.
     * 꽂는 순간의 연결 순간 경주(ADR-0030)가 상주를 써야 120Hz 라 '다시 꽂으면'
     */
    static String pacerLine(PacesetterStatus p, boolean lost) {
        if (p == PacesetterStatus.WIRELESS_OFF) return Texts.get(R.string.headline_wireless_off);
        if (p == PacesetterStatus.NOT_PAIRED && lost) return Texts.get(R.string.headline_pairing_lost);
        return Texts.get(R.string.headline_pacer, pacerTodo(p));
    }

    /** 기준 화면이 모니터가 아닐 때 사람이 할 일 한 마디 (PacesetterStatus 의 상태마다) */
    static String pacerTodo(PacesetterStatus p) {
        switch (p) {
            case WIRELESS_OFF: return Texts.get(R.string.pacer_todo_wireless);   // 쓰이지 않음, switch 를 다 채우려고 둠 (머리줄은 pacerLine 이 따로)
            case WIRELESS_UNKNOWN: return Texts.get(R.string.pacer_todo_wireless_check);
            case NO_PORT: return Texts.get(R.string.pacer_todo_port);
            case PAIRING: return Texts.get(R.string.pacer_todo_code);
            case NOT_PAIRED: return Texts.get(R.string.pacer_todo_pair);   // 풀렸으면 pacerLine 이 따로
            case OFF: return Texts.get(R.string.pacer_todo_on);
            case NO_GUEST: return Texts.get(R.string.pacer_todo_guest);
            case INSTALLING: case WORKING: case PAIRED: return Texts.get(R.string.pacer_todo_working);
            default: return Texts.get(R.string.pacer_todo_retry);   // IGNORED · FAILED (APPLIED·NO_MONITOR 는 여기 오지 않는다)
        }
    }
}
