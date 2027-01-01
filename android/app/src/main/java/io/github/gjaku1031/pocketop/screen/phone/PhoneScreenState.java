package io.github.gjaku1031.pocketop.screen.phone;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.camera.CameraList;
import io.github.gjaku1031.pocketop.media.MicChoice;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 폰 화면 상태 묶음 (용어집): 폰 화면을 한 번 그리는 데 쓰는 값 전부. 모든 페이지(홈·데스크탑·마이크·카메라·오디오 출력·문라이트 잡기 띠)와
 * 머리줄이 이 묶음 하나로 그린다. 다시 그릴 때마다 {@link PhoneScreenGather 폰 화면 상태 모으기}가 새로 모은다.
 * <ul>
 * <li>머리줄 값({@link PhoneHeadline.State})을 품는다. 카메라·마이크 사용 중({@code MediaInUse.Snapshot})은 그 안에 통째로 있다.</li>
 * <li>디버그 가짜 머리줄은 {@link #withHeadline} 한 길로 바꿔 끼운다.</li>
 * <li>Camera2 를 묻는 카메라 목록·마이크 장치 목록은 그 페이지가 보일 때만 담는다 (없으면 null).</li>
 * <li>모니터 요약({@link MonitorSummary}): 설정의 모니터 묶음과 모니터 상태 창. 사용량·배터리는 묶음 밖에서 따로 그린다 ({@code UsagePanel}).</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class PhoneScreenState {
    /** 오디오 출력 장치 하나: 고를 열쇠({@code AudioOut.key})와 보일 이름 */
    static final class Output {
        public final String key, label;
        Output(String key, String label) { this.key = key; this.label = label; }
    }

    /** 오디오 출력 페이지의 한 줄. 이 목록이 바뀔 때만 그 페이지를 다시 만든다 */
    public static final class AudioRow {
        public final String key, label;
        /** 줄 아래 작은 글 (자동 줄의 '지금: …'), 없으면 null */
        final String sub;
        /** 고른 줄 */
        public final boolean on;

        AudioRow(String key, String label, String sub, boolean on) {
            this.key = key; this.label = label; this.sub = sub; this.on = on;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof AudioRow)) return false;
            AudioRow r = (AudioRow) o;
            return key.equals(r.key) && label.equals(r.label) && Objects.equals(sub, r.sub) && on == r.on;
        }

        @Override public int hashCode() { return Objects.hash(key, label, sub, on); }

        @Override public String toString() { return (on ? "● " : "○ ") + label + (sub == null ? "" : " (" + sub + ")"); }
    }

    /** 오디오 출력 자동 줄의 열쇠 */
    static final String AUTO = io.github.gjaku1031.pocketop.gui.AudioOut.AUTO;

    final PhoneScreenTiles.Page page;
    final PhoneHeadline.State headline;
    final MonitorApp app;
    /** 게임 스트리밍 타일의 부제. 꺼져 있으면 null */
    final String moonLabel;
    final boolean mouse, keyboard;
    /** 우분투에 데스크탑이 깔려 있음 ({@code GuestState.desktopUsable}) */
    final boolean desktopInstalled;
    /** 데스크탑이 뜨지 않는다: 타일을 누르면 다시 띄운다 ({@link MonitorApps#desktopFailed}) */
    final boolean desktopFailed;
    /** Windows 프로그램 준비 중이거나 안 됨: 데스크탑 타일의 부제 */
    final PhoneScreenGather.Wine wine;
    /** 도는 우분투 설치의 걸음. 없거나 모르면 null */
    final io.github.gjaku1031.pocketop.guest.UbuntuSetup.Walk walk;
    /** 고른 소리 출력 ("auto" 또는 장치 열쇠) */
    final String audioTarget;
    /** 지금 실제로 나가는 출력의 이름 (null = 시스템 기본) */
    final String audioNow;
    /** 고를 출력 장치 (같은 열쇠는 하나만) */
    final List<Output> outputs;
    final String micKey, cameraKey, orientation;
    /** 마이크 페이지가 보일 때만: 붙은 입력 장치 + 무음. 아니면 null */
    final List<MicChoice.Entry> mics;
    /** 카메라 페이지가 보일 때만: 열 수 있는 카메라 + 끄기. 아니면 null */
    final List<CameraList.Entry> cams;
    /** 모니터 요약 */
    final MonitorSummary monitor;
    /** 자식 프로세스 한도 (홈의 데스크탑 타일 부제) */
    final PhoneScreenGather.DesktopLimit desktopLimit;
    /** 오른쪽 칸을 보인다. 아래 두 자리는 이에 맞는 것이다 ({@code HomeSlots.Area.when}) */
    final boolean side;
    /** 저장된 홈 타일의 자리 ({@link io.github.gjaku1031.pocketop.settings.HomeSlots}). 비었으면 처음 배치 */
    final String homeTiles;
    /** 저장된 데스크탑 페이지 타일의 자리 */
    final String desktopTiles;
    /** 쓰는 사람이 만든 타일 */
    final PhoneScreenGather.Mine mine;
    /** Pocketop 알림 */
    final NoticeBoard notices;
    /** 설정 페이지가 보일 때만: 그 페이지가 읽는 값. 아니면 null */
    final SettingsPage.Values settings;

    private PhoneScreenState(Builder b) {
        page = b.page;
        headline = b.headline;
        app = b.app;
        moonLabel = b.moonLabel;
        mouse = b.mouse;
        keyboard = b.keyboard;
        desktopInstalled = b.desktopInstalled;
        desktopFailed = b.desktopFailed;
        wine = b.wine;
        walk = b.walk;
        audioTarget = b.audioTarget;
        audioNow = b.audioNow;
        outputs = List.copyOf(b.outputs);
        micKey = b.micKey;
        cameraKey = b.cameraKey;
        orientation = b.orientation;
        mics = b.mics;
        cams = b.cams;
        monitor = b.monitor;
        desktopLimit = b.desktopLimit;
        side = b.side;
        homeTiles = b.homeTiles;
        desktopTiles = b.desktopTiles;
        mine = b.mine;
        notices = b.notices;
        settings = b.settings;
    }

    /** 머리줄만 바꾼 묶음 (디버그 {@code debug headline …}). 가짜 세상에서는 데스크탑이 깔려 있다고 본다: 우분투 없음 여부는 가짜 머리줄이 정한다 */
    PhoneScreenState withHeadline(PhoneHeadline.State h) {
        Builder b = toBuilder();
        b.headline = h;
        b.desktopInstalled = true;
        return b.build();
    }

    // ================= 묶음 → 페이지 (타일은 PhoneScreenTiles) =================
    /** 데스크탑 타일로 띄울 수 있는가 */
    boolean desktopUsable() { return !headline.guest.unusable() && desktopInstalled; }


    /**
     * 오디오 출력 페이지의 줄: 맨 위 자동(지금 나가는 곳), 그 아래 출력 장치. 고른 줄이 켜짐
     *
     * @return 줄들 (맨 위가 자동)
     */
    public List<AudioRow> audioRows() {
        List<AudioRow> rows = new ArrayList<>();
        rows.add(new AudioRow(AUTO, Texts.get(R.string.pocketop_audio_auto), Texts.get(R.string.pocketop_audio_now, audioNow == null ? Texts.get(R.string.pocketop_audio_default) : audioNow), AUTO.equals(audioTarget)));
        for (Output o : outputs) rows.add(new AudioRow(o.key, o.label, null, o.key.equals(audioTarget)));
        return rows;
    }

    Builder toBuilder() {
        Builder b = new Builder();
        b.page = page; b.headline = headline; b.app = app; b.moonLabel = moonLabel; b.mouse = mouse; b.keyboard = keyboard;
        b.desktopInstalled = desktopInstalled; b.desktopFailed = desktopFailed; b.wine = wine; b.walk = walk; b.audioTarget = audioTarget; b.audioNow = audioNow; b.outputs = new ArrayList<>(outputs);
        b.micKey = micKey; b.cameraKey = cameraKey; b.orientation = orientation; b.mics = mics; b.cams = cams; b.monitor = monitor;
        b.desktopLimit = desktopLimit;
        b.side = side;
        b.homeTiles = homeTiles;
        b.desktopTiles = desktopTiles;
        b.mine = mine;
        b.notices = notices;
        b.settings = settings;
        return b;
    }

    /** 묶음 만들기. 빈 값은 조용한 기본 (시험이 필요한 것만 바꾼다) */
    public static final class Builder {
        PhoneScreenTiles.Page page = PhoneScreenTiles.Page.HOME;
        PhoneHeadline.State headline = new PhoneHeadline.State(false, PhoneHeadline.Guest.OK,
                io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus.APPLIED, false);
        MonitorApp app = MonitorApp.DESKTOP;
        String moonLabel;
        boolean mouse = true, keyboard = true, desktopInstalled = true, desktopFailed;
        PhoneScreenGather.Wine wine = PhoneScreenGather.Wine.NONE;
        io.github.gjaku1031.pocketop.guest.UbuntuSetup.Walk walk;
        String audioTarget = AUTO, audioNow;
        List<Output> outputs = new ArrayList<>();
        String micKey = MicChoice.BUILTIN, cameraKey = CameraList.FRONT, orientation = "landscape";
        List<MicChoice.Entry> mics;
        List<CameraList.Entry> cams;
        MonitorSummary monitor = MonitorSummary.NONE;
        boolean side = true;
        PhoneScreenGather.DesktopLimit desktopLimit = PhoneScreenGather.DesktopLimit.OPEN;
        String homeTiles = "", desktopTiles = "";
        PhoneScreenGather.Mine mine = PhoneScreenGather.Mine.NONE;
        NoticeBoard notices = NoticeBoard.NONE;
        SettingsPage.Values settings;

        Builder page(PhoneScreenTiles.Page p) { page = p; return this; }
        /**
         * 머리줄 값을 넣는다.
         *
         * @param h 머리줄 값
         * @return 이 빌더
         */
        public Builder headline(PhoneHeadline.State h) { headline = h; return this; }
        /**
         * 모니터 앱과 문라이트 타일의 작은 글씨를 넣는다.
         *
         * @param a    지금 모니터 앱
         * @param moon 문라이트 타일의 작은 글씨 ({@code MoonlightStream.label})
         * @return 이 빌더
         */
        public Builder app(MonitorApp a, String moon) { app = a; moonLabel = moon; return this; }
        Builder capture(boolean m, boolean k) { mouse = m; keyboard = k; return this; }
        /**
         * 데스크탑이 깔렸는지 넣는다.
         *
         * @param d 깔렸으면 참
         * @return 이 빌더
         */
        public Builder desktopInstalled(boolean d) { desktopInstalled = d; return this; }
        Builder desktopFailed(boolean f) { desktopFailed = f; return this; }
        Builder wine(PhoneScreenGather.Wine w) { wine = w; return this; }
        Builder walk(io.github.gjaku1031.pocketop.guest.UbuntuSetup.Walk w) { walk = w; return this; }
        Builder audio(String target, String now) { audioTarget = target == null ? AUTO : target; audioNow = now; return this; }
        Builder output(String key, String label) { outputs.add(new Output(key, label)); return this; }
        Builder mic(String key, List<MicChoice.Entry> list) { micKey = key; mics = list; return this; }
        Builder camera(String key, String orient, List<CameraList.Entry> list) { cameraKey = key; orientation = orient; cams = list; return this; }
        Builder monitor(MonitorSummary m) { monitor = m; return this; }
        /**
         * 데스크탑을 막는 자식 프로세스 제한의 상태를 넣는다.
         *
         * @param l 제한의 상태
         * @return 이 빌더
         */
        public Builder desktopLimit(PhoneScreenGather.DesktopLimit l) { desktopLimit = l; return this; }
        Builder side(boolean on) { side = on; return this; }
        Builder homeTiles(String saved) { homeTiles = saved; return this; }
        Builder desktopTiles(String saved) { desktopTiles = saved; return this; }
        Builder mine(PhoneScreenGather.Mine m) { mine = m; return this; }
        Builder notices(NoticeBoard n) { notices = n; return this; }
        Builder settings(SettingsPage.Values v) { settings = v; return this; }

        /**
         * 넣은 값으로 묶음을 만든다.
         *
         * @return 새 묶음
         */
        public PhoneScreenState build() { return new PhoneScreenState(this); }
    }
}
