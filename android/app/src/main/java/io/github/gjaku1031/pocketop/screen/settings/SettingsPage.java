package io.github.gjaku1031.pocketop.screen.settings;

import io.github.gjaku1031.pocketop.screen.phone.MonitorSummary;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.Pairing;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch;
import io.github.gjaku1031.pocketop.settings.BackgroundColor;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.TermTheme;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 설정 화면에 무엇을 보이고 누르면 어느 명령을 부르는지 (ADR-0035). 값의 범위와 저장은 명령 코어의 것이고 여기는 고를 것만 안다.
 * <p>
 * 항목을 더하려면 {@link #rows} 의 묶음에 줄 하나, 누름이 명령이면 {@link #press} 에 하나. 줄이 없는 묶음은 화면에 나오지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 그리는 쪽은 {@link SettingsView}.
 */
public final class SettingsPage {
    private SettingsPage() { }

    /** 왼쪽의 묶음 (기획서 3.2). 우분투의 줄은 {@link SettingsUbuntu} */
    public enum Group {
        LOOK(R.string.settings_group_look), TERMINAL(R.string.home_phone_terminal), INPUT(R.string.settings_group_input),
        MONITOR(R.string.monitor_title), UBUNTU(R.string.settings_group_ubuntu),
        CONNECTION(R.string.settings_group_connection), ABOUT(R.string.settings_group_about);

        private final int title;
        Group(int title) { this.title = title; }
        String title() { return Texts.get(title); }
    }

    /**
     * 화면이 읽는 값.
     * @param stored   저장된 설정 (키 → 값). 저장된 적이 없는 키는 없다
     * @param themes   고를 수 있는 터미널 색 테마
     * @param devBuild 폰에서 시험하는 debug 종류인가
     * @param skip     '생체 확인 건너뛰기' 가 켜져 있다
     * @param version  앱의 판
     * @param update   업데이트 상태 한 줄
     * @param connection 저장된 설정이 아니라 폰에서 읽는 것
     * @param ubuntu   우분투 묶음의 값
     * @param monitor  모니터 요약. 폰 화면 상태 모으기가 끼운다 ({@link #monitor(MonitorSummary)})
     */
    public record Values(Map<String, ?> stored, List<TermTheme> themes, boolean devBuild, boolean skip, String version, String update, Connection connection,
            SettingsUbuntu.Ubuntu ubuntu, MonitorSummary monitor) {
        public static final Values NONE = new Values(Map.of(), List.of(), false, false, "", "", Connection.NONE, SettingsUbuntu.Ubuntu.NONE);

        /**
         * 모니터 요약 없이 값을 만든다 ({@link MonitorSummary#NONE}).
         *
         * @param stored     저장된 설정
         * @param themes     고를 수 있는 터미널 테마
         * @param devBuild   debug 종류인가
         * @param skip       '생체 확인 건너뛰기' 가 켜져 있다
         * @param version    앱의 판
         * @param update     업데이트 상태 한 줄
         * @param connection 폰에서 읽는 것
         * @param ubuntu     우분투 묶음의 값
         */
        public Values(Map<String, ?> stored, List<TermTheme> themes, boolean devBuild, boolean skip, String version, String update, Connection connection,
                SettingsUbuntu.Ubuntu ubuntu) {
            this(stored, themes, devBuild, skip, version, update, connection, ubuntu, MonitorSummary.NONE);
        }

        /**
         * 모니터 요약만 바꾼 값.
         *
         * @param m 모니터 요약
         * @return 새 값
         */
        public Values monitor(MonitorSummary m) { return new Values(stored, themes, devBuild, skip, version, update, connection, ubuntu, m); }

        boolean developer() { return Boolean.TRUE.equals(stored.get(PocketopSettings.DEVELOPER)); }
    }

    /**
     * 연결과 권한 묶음이 읽는 것.
     * @param wireless  폰의 무선 디버깅을 아는 만큼 (Pocketop 이 쓰기로 했는지와 따로)
     * @param inputFailure 켜 둔 '다른 앱을 열어도 모니터로' 가 되지 않는 까닭 ({@code shellinput.ShellInput#failure}). 없으면 null
     * @param clipFailure 그 스위치를 켜 둔 동안 다른 앱에서 복사한 글을 바로 받지 못하는 까닭 ({@code clip.ClipAway}). 없으면 null
     * @param keptOff   무선 디버깅이 꺼진 것을 스스로 끄기가 맡고 있다 ({@code pacesetter.WirelessAutoOff#keepsOff}): 꺼져 있어도 켜기를 조르지 않는다
     * @param usb       스스로 끄기를 쉬게 하는 USB 디버깅: 꺼짐이나 모름, 그 때문이 아니면 켜짐 ({@code pacesetter.WirelessAutoOff#usbBlocks}): ⓘ 가 그 이유를 말한다 (줄은 그냥 준비됨: USB 디버깅을 권하지 않는다)
     * @param usbNow    USB 디버깅을 아는 만큼 (위 {@code usb} 와 달리 스스로 끄기와 상관없이): 확실히 켜져 있지 않으면 폰 화면을 끄지 않고 어둡게만 한다
     * @param phoneFiles 우분투에서 폰 파일 쓰기의 지금 상태
     */
    public record Connection(Known wireless, Pairing pairing, PacesetterStatus pacesetter, String inputFailure, String clipFailure, boolean keptOff, Known usb,
                             Known usbNow, PhoneFilesSwitch.State phoneFiles) {
        Connection(Known wireless, Pairing pairing, PacesetterStatus pacesetter, String inputFailure, String clipFailure, boolean keptOff, Known usb, Known usbNow) {
            this(wireless, pairing, pacesetter, inputFailure, clipFailure, keptOff, usb, usbNow, PhoneFilesSwitch.State.OFF);
        }

        Connection(Known wireless, Pairing pairing, PacesetterStatus pacesetter) { this(wireless, pairing, pacesetter, null, null, false, Known.ON, Known.ON); }

        public static final Connection NONE = new Connection(Known.OFF, Pairing.NONE, PacesetterStatus.OFF);
    }

    enum Kind { /** 홈과 같은 타일: 누르면 바로 뒤집는다 (결정 66) */ TILE, /** 누르면 고를 것이 뜬다 */ PICK, /** － 와 ＋ */ STEP, /** 켬·끔 */ SWITCH, /** 바로 한다 */ RUN, /** 다른 페이지로 */ OPEN, /** 보기만 */ INFO, /** 보기만, 값이 문제를 알린다 */ PROBLEM,
        /** 값 옆의 '변경 ▾' 단추: 값만으로는 바꿀 수 있는 줄인지 모른다 */ CHANGE, /** 값 옆의 '목록 보기' 단추: 고르지는 못한다 */ VIEW }

    /**
     * 설정 줄 하나.
     * @param value  지금 값 (없으면 null)
     * @param sub    작은 글: 지금 상태나 짧은 값 (없으면 null)
     * @param on     스위치가 켜졌는지
     * @param info   ⓘ 를 누르면 펴지는 긴 설명: 하는 법·까닭 (없으면 null, ⓘ 도 없다)
     * @param button 줄 오른쪽의 단추: 누르면 이 줄을 누른 것으로 친다 (없으면 null)
     * @param tap    줄을 누르면 할 일의 이름. 없으면(null) {@code id} 로 가른다. 스위치 줄에 이것이 있으면 오른쪽 켬·끔은 따로 눌린다 ({@link #flip})
     */
    public record Row(String id, Kind kind, String label, String value, String sub, boolean on, String info, Row button, String tap) {
        /**
         * ⓘ·단추·할 일 이름 없는 줄을 만든다.
         *
         * @param id    줄 id (설정 키나 할 일)
         * @param kind  줄의 꼴
         * @param label 제목
         * @param value 고른 값의 글 (없으면 null)
         * @param sub   작은 글 (없으면 null)
         * @param on    스위치가 켜졌는지
         */
        public Row(String id, Kind kind, String label, String value, String sub, boolean on) { this(id, kind, label, value, sub, on, null, null, null); }

        /**
         * ⓘ 설명을 단다.
         *
         * @param text ⓘ 의 설명
         * @return 같은 줄에 ⓘ 설명을 단 것
         */
        public Row explain(String text) { return new Row(id, kind, label, value, sub, on, text, button, tap); }

        /**
         * 오른쪽 켬·끔을 눌렀을 때의 줄. 켜져 있으면 줄의 할 일을 떼어 그냥 끄고, 꺼져 있으면 줄을 누른 것과 같다
         * @return 스위치를 누른 것으로 넘길 줄
         */
        public Row flip() { return on ? new Row(id, kind, label, value, sub, on, info, button, null) : this; }
    }

    /** 고를 것 하나 */
    public record Option(String value, String label, boolean on) { }

    /** 열쇠가 아닌 줄의 이름 */
    private static final String VERSION = "version", LICENSES = "licenses", REPORT = "report", UPDATE = "update", SKIP = "skip",
            PAIR = "pair", WIRELESS_ON = "wireless_on", WIRELESS_ON_PAIR = "wireless_on_pair", WIRELESS_SETTINGS = "wireless_settings", WIRELESS_IDLE = "wireless_idle", GUIDE = "guide", PACER_AGAIN = "pacesetter_again",
            PACER_STATE = "pacesetter_state", VIDEO_UNABLE = "video_decode_unable", MONITOR_STATE = "monitor_state", CABLE_HELP = "cable_help", MONITOR_NAME = "monitor_name", RATE_RETRY = "monitor_rate_retry", MONITOR_RESOLUTION = "monitor_resolution";

    static List<Group> groups(Values v) {
        List<Group> out = new ArrayList<>();
        for (Group g : Group.values()) if (!rows(g, v).isEmpty()) out.add(g);
        return out;
    }

    /**
     * 그 묶음에 보일 줄들. 개발판·개발자 옵션에 따라 줄이 빠진다.
     *
     * @param g 묶음
     * @param v 설정 화면의 값
     * @return 줄들 (보일 차례, 비면 그 묶음을 보이지 않는다)
     */
    public static List<Row> rows(Group g, Values v) {
        List<Row> out = new ArrayList<>();
        switch (g) {
            case LOOK:
                out.add(pick(PocketopSettings.PHONE_COLOR, null, v));
                out.add(side(v));
                out.add(pick(PocketopSettings.LANGUAGE, null, v).explain(Texts.get(R.string.settings_language_sub)));
                break;
            case TERMINAL:
                // 결정 114: 글자 크기·색 테마·글꼴만. 고르는 것은 들어 있는 것 가운데서
                // 명령의 답은 묶음 없이 읽혀 "터미널 글꼴" 이라 하고, 여기서는 묶음이 말하므로 뗀다
                out.add(steps(PocketopSettings.PHONE_TEXT_SIZE, Texts.get(R.string.settings_text_size), v));
                out.add(new Row(PocketopSettings.TERM_THEME, Kind.PICK, Texts.get(R.string.settings_term_theme), theme(v).label(), null, false));
                out.add(pick(PocketopSettings.TERM_FONT, Texts.get(R.string.settings_term_font), null, v));
                break;
            case INPUT:
                out.add(pick(PocketopSettings.HANGUL_TOGGLE, null, v));
                for (String key : List.of(PocketopSettings.MOUSE_SPEED, PocketopSettings.CURSOR_SCALE)) out.add(steps(key, slider(key).label(), v));
                out.add(shellInput(v));
                break;
            case UBUNTU:
                out.addAll(SettingsUbuntu.rows(v.ubuntu));
                if (v.ubuntu.desktopDone()) out.add(videoDecode(v));
                break;
            case MONITOR: monitor(out, v); break;
            case CONNECTION: connection(out, v); break;
            case ABOUT:
                out.add(new Row(VERSION, Kind.INFO, Texts.get(R.string.settings_version), v.version, null, false));
                out.add(new Row(UPDATE, Kind.RUN, Texts.get(R.string.settings_update), v.update, null, false).explain(Texts.get(R.string.settings_update_sub)));
                // 가상 머신의 판은 채널이 하나다 (update/Channel)
                if (!v.ubuntu.inVm()) out.add(pick(PocketopSettings.UPDATE_CHANNEL, null, v).explain(Texts.get(R.string.settings_channel_sub)));
                out.add(new Row(REPORT, Kind.OPEN, Texts.get(R.string.settings_report), null, null, false).explain(Texts.get(R.string.settings_report_sub)));
                out.add(new Row(LICENSES, Kind.OPEN, Texts.get(R.string.settings_licenses), null, null, false));
                out.add(new Row(PocketopSettings.DEVELOPER, Kind.SWITCH, Texts.get(R.string.settings_developer), null, null, v.developer()).explain(Texts.get(R.string.settings_developer_sub)));
                // 무선 디버깅 스스로 끄기는 늘 하는 동작이라 줄이 없다: 끄는 것은 명령뿐 (결정 131)
                // 생체 확인 건너뛰기: 개발판에서 개발자 옵션을 켰을 때만 보인다
                if (v.developer() && v.devBuild)
                    out.add(new Row(SKIP, Kind.SWITCH, Texts.get(R.string.settings_skip), null, null, v.skip).explain(Texts.get(R.string.settings_skip_sub)));
                break;
            default: break;
        }
        return out;
    }

    /** 오른쪽 칸 열기·닫기. 칸의 위젯은 정해져 있다 ({@code widget.BuiltinWidgets#SIDE}, ADR-0069) */
    private static Row side(Values v) {
        boolean on = !"off".equals(String.valueOf(v.stored.get(PocketopSettings.SIDE_COLUMN)));
        return new Row(PocketopSettings.SIDE_COLUMN, Kind.SWITCH, Texts.get(R.string.widgets_side_show), null, null, on)
                .explain(Texts.get(on ? R.string.widgets_side_on : R.string.widgets_side_off));
    }

    private static void monitor(List<Row> out, Values v) {
        MonitorSummary m = v.monitor;
        Connection c = v.connection;
        if (m.problem() != null) out.add(new Row(MONITOR_STATE, Kind.PROBLEM, Texts.get(R.string.monitor_state), m.problem(), null, false));
        if (!m.connected()) out.add(new Row(CABLE_HELP, Kind.OPEN, Texts.get(R.string.cable_help), null, m.plugged() ? Texts.get(R.string.cable_help_plugged) : null, false));
        out.add(new Row(MONITOR_NAME, Kind.INFO, Texts.get(R.string.monitor_name), m.connected() ? m.name() : Texts.get(R.string.monitor_not_connected), null, false));
        if (m.connected()) {
            out.add(new Row(MONITOR_RESOLUTION, Kind.INFO, Texts.get(R.string.monitor_resolution), m.resolution(), null, false));
            out.add(new Row(PocketopSettings.MONITOR_HZ, m.canPick() ? Kind.CHANGE : Kind.VIEW, MonitorSummary.rateLabel(), m.rateText(),
                    m.pickWaits() ? Texts.get(R.string.monitor_rate_next) : null, false).explain(Texts.get(R.string.monitor_rate_note)));
        }
        // 물러난 모니터: 켜졌다 꺼졌다 해서 뽑아 둔 채로도 다시 시도할 수 있게, 모니터가 없어도 보인다
        if (m.heldBack())
            out.add(new Row(RATE_RETRY, Kind.RUN, Texts.get(R.string.monitor_rate_retry), null, Texts.get(R.string.monitor_rate_retry_sub, m.heldHz() + "Hz"), false)
                    .explain(Texts.get(R.string.monitor_rate_retry_info, m.heldHz() + "Hz")));
        Known usb = v.connection.usbNow;
        out.add(pick(PocketopSettings.PHONE_SCREEN_OFF, usb == Known.ON ? null
                : Texts.get(usb == Known.OFF ? R.string.settings_phone_screen_usb_off : R.string.settings_phone_screen_usb_unknown), v).explain(Texts.get(R.string.settings_phone_screen_off_sub)));
        // 기준 화면: 무선 디버깅을 쓰지 않으면 켜고 끌 것이 없고, 페어링 전에는 다시 걸어도 걸리지 않는다. 그때도 지금 상태와 할 일은 보인다
        boolean use = toggle(PocketopSettings.WIRELESS_USE, v).on;
        Row pacer = toggle(PocketopSettings.PACESETTER, v);
        if (use) out.add(new Row(pacer.id, pacer.kind, pacer.label, null, null, pacer.on).explain(Texts.get(R.string.settings_pacesetter_sub)));
        if (use && pacer.on && c.pairing == Pairing.PAIRED)
            out.add(new Row(PACER_AGAIN, Kind.RUN, Texts.get(R.string.settings_pacesetter_again), c.pacesetter.sub(), null, false).explain(c.pacesetter.message()));
        else if (!use || pacer.on)
            out.add(new Row(PACER_STATE, Kind.INFO, Texts.get(R.string.monitor_pacesetter), c.pacesetter.sub(), null, false).explain(c.pacesetter.message()));
    }

    /** 쓸 수 없어도 켜고 끌 수 있다: 까닭이 풀리면 저절로 된다 */
    private static Row shellInput(Values v) {
        Row r = toggle(PocketopSettings.SHELL_INPUT, v);
        String why = shellInputUnable(v, r.on);
        String clip = why == null && r.on ? v.connection.clipFailure : null;   // 입력부터 안 되면 그 까닭이 먼저다
        String sub = why != null ? Texts.get(R.string.settings_shell_input_unable, why) : clip != null ? Texts.get(R.string.settings_clip_away_unable, clip) : null;
        return new Row(r.id, r.kind, r.label, null, sub, r.on).explain(Texts.get(R.string.settings_shell_input_sub));
    }

    /** 입력 상주를 띄울 수 없는 까닭 (null = 쓸 수 있다). 차례는 {@code pacesetter.PhoneShell} 이 붙기 전에 보는 것과 같다: 먼저 풀 것이 먼저다 */
    private static String shellInputUnable(Values v, boolean on) {
        Connection c = v.connection;
        if (!toggle(PocketopSettings.WIRELESS_USE, v).on) return Texts.get(R.string.shell_not_used);
        if (!v.ubuntu.installed() && !v.ubuntu.inVm()) return Texts.get(R.string.pacer_todo_guest);
        if (c.pairing != Pairing.PAIRED) return Texts.get(R.string.pacer_todo_pair);
        if (c.wireless == Known.OFF && !c.keptOff) return Texts.get(R.string.pacer_todo_wireless);
        return on ? c.inputFailure : null;
    }

    /** 영상 하드웨어 해독: 되는 폰에서만 스위치다 (ADR-0085, 0087). 데스크톱을 다시 열어야 바뀌는 것과 브라우저의 옵션은 ⓘ 에 */
    private static Row videoDecode(Values v) {
        Row r = toggle(PocketopSettings.VIDEO_DECODE, v);
        String info = Texts.get(v.ubuntu.inVm() ? R.string.settings_video_decode_sub_vm : R.string.settings_video_decode_sub);
        if (!v.ubuntu.videoDecode())
            return new Row(VIDEO_UNABLE, Kind.INFO, r.label, Texts.get(v.ubuntu.inVm() ? R.string.settings_video_decode_no_chip : R.string.settings_video_decode_unable), null, false).explain(info);
        UbuntuSetup.Note note = r.on ? v.ubuntu.videoNote() : null;
        if (note == null) return new Row(r.id, r.kind, r.label, null, null, r.on).explain(info);
        String sub = Texts.get(note.checking() ? R.string.settings_video_decode_checking : R.string.settings_video_decode_waiting);
        return new Row(r.id, r.kind, r.label, null, sub, r.on).explain(note.text() + "\n\n" + info);
    }

    private static void connection(List<Row> out, Values v) {
        Connection c = v.connection;
        out.add(wireless(v));
        Row auto = toggle(PocketopSettings.AUTO_START, v);
        out.add(new Row(auto.id, auto.kind, auto.label, null, null, auto.on).explain(Texts.get(R.string.settings_auto_start_sub)));
        Row files = toggle(PocketopSettings.PHONE_FILES, v);
        // 껐어도 권한이 남아 있으면 링크로 닿는다: 꺼짐으로만 보이지 않게
        String left = c.phoneFiles == PhoneFilesSwitch.State.ENDING ? Texts.get(R.string.settings_phone_files_ending)
                : c.phoneFiles == PhoneFilesSwitch.State.ALLOWED ? Texts.get(R.string.settings_phone_files_allowed) : null;
        out.add(new Row(files.id, files.kind, files.label, null, left, c.phoneFiles == PhoneFilesSwitch.State.ON).explain(Texts.get(R.string.settings_phone_files_sub)));
        Row awake = toggle(PocketopSettings.KEEP_AWAKE, v);
        out.add(new Row(awake.id, awake.kind, awake.label, null, null, awake.on).explain(Texts.get(R.string.settings_keep_awake_sub)));
        out.add(new Row(GUIDE, Kind.OPEN, Texts.get(R.string.settings_guide), null, null, false));
    }

    /**
     * '무선 디버깅' 한 줄: 스위치와 페어링을 같이 ({@link WirelessRow}). 줄의 글은 지금 상태, 누르면 다음 할 일, 긴 안내는 ⓘ 뒤.
     * 끈 채로 안 되는 것의 까닭은 능력표가 들어오면 그것을 보인다
     */
    private static Row wireless(Values v) {
        Connection c = v.connection;
        Row use = toggle(PocketopSettings.WIRELESS_USE, v);
        WirelessRow.Look look = WirelessRow.of(use.on, c.pairing, c.pacesetter, c.wireless, c.keptOff);
        String how = !use.on ? Texts.get(R.string.settings_wireless_use_off)
                : Texts.get(R.string.settings_wireless_use_on) + "\n\n"
                        + Texts.get(c.usb == Known.OFF ? R.string.settings_wireless_usb_info
                                : c.usb == Known.UNKNOWN ? R.string.settings_wireless_usb_unknown_info : R.string.settings_wireless_use_on_auto_off);
        String info = how + "\n\n" + Texts.get(R.string.settings_pair_sub);
        Row again = look.pairAgain() ? new Row(PAIR, Kind.RUN, Texts.get(R.string.page_pc_pair_again), null, null, false) : null;
        return new Row(use.id, Kind.SWITCH, use.label, null, look.text(), use.on, info, again, tap(look));
    }

    private static String tap(WirelessRow.Look look) {
        switch (look.tap()) {
            case SWITCH_ON: return look.pairOnSwitch() ? WIRELESS_ON_PAIR : WIRELESS_ON;
            case PAIR: return PAIR;
            case DEVELOPER: return WIRELESS_SETTINGS;
            default: return WIRELESS_IDLE;
        }
    }

    /** "on"/"off" 설정의 스위치 줄 */
    private static Row toggle(String key, Values v) {
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(key);
        return new Row(key, Kind.SWITCH, c.label(), null, null, "on".equals(chosen(c, v)));
    }

    /** － 와 ＋ 로 바꾸는 줄 */
    private static Row steps(String key, String label, Values v) { return new Row(key, Kind.STEP, label, slider(key).format(number(key, v)), null, false); }

    private static Row pick(String key, String sub, Values v) { return pick(key, PocketopSettings.item(key).label(), sub, v); }

    private static Row pick(String key, String label, String sub, Values v) {
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(key);
        String now = chosen(c, v), value = now;
        for (int n = 0; n < c.values.length; n++) if (c.values[n].equals(now)) value = c.label(n);
        if (key.equals(PocketopSettings.PHONE_COLOR) && BackgroundColor.parse(now) != null) value = Texts.get(R.string.settings_pocketop_color_code, now);   // 직접 고른 색
        return new Row(key, Kind.PICK, label, value, sub, false);
    }

    private static String chosen(PocketopSettings.Choice c, Values v) {
        Object s = v.stored.get(c.key);
        return s == null ? c.def : String.valueOf(s);
    }

    private static TermTheme theme(Values v) {
        Object s = v.stored.get(PocketopSettings.TERM_THEME);
        for (TermTheme t : v.themes) if (t.name.equals(s)) return t;
        return TermTheme.BUILT_IN.get(0);
    }

    private static PocketopSettings.Slider slider(String key) { return (PocketopSettings.Slider) PocketopSettings.item(key); }

    private static float number(String key, Values v) {
        Object s = v.stored.get(key);
        return s instanceof Number ? ((Number) s).floatValue() : slider(key).def;
    }

    /**
     * {@link Kind#PICK} 줄의 고를 것
     *
     * @param id 줄 id
     * @param v  설정 화면의 값
     * @return 고를 것들
     */
    public static List<Option> options(String id, Values v) {
        List<Option> ubuntu = SettingsUbuntu.options(id, v.ubuntu);
        if (ubuntu != null) return ubuntu;
        List<Option> out = new ArrayList<>();
        if (id.equals(PocketopSettings.TERM_THEME)) {
            for (TermTheme t : v.themes) out.add(new Option(t.name, t.label(), t.name.equals(theme(v).name)));
            return out;
        }
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(id);
        for (int n = 0; n < c.values.length; n++) out.add(new Option(c.values[n], c.label(n), c.values[n].equals(chosen(c, v))));
        // 배경색: 미리 둔 둘 뒤에 직접 고르기 (사용자 12-20). 고른 색이 있으면 그 코드를 함께 보인다
        if (id.equals(PocketopSettings.PHONE_COLOR)) {
            String now = chosen(c, v);
            boolean mine = BackgroundColor.parse(now) != null;
            out.add(new Option(CUSTOM_COLOR, mine ? Texts.get(R.string.settings_color_custom_now, now) : Texts.get(R.string.settings_color_custom), mine));
        }
        return out;
    }

    /**
     * 배경색의 '직접 고르기' ({@link #options}). 이것을 고르면 값을 넣지 않고 색을 고르는 창을 띄운다 ({@code ColorPicker})
     */
    public static final String CUSTOM_COLOR = "custom-color";

    // ================= 누름 → 할 일 =================
    /**
     * 부를 명령과 인자. 명령이 아닌 것은 command 가 null 이고 what 으로 가른다.
     *
     * @param what    할 일의 꼴
     * @param command 부를 명령, 명령이 아니면 null
     * @param args    명령의 인자
     * @param then    명령이 잘 된 뒤 이어 부를 명령 (인자 없음). 없으면 null
     */
    public record Press(What what, String command, Map<String, String> args, String then) {
        /**
         * 이어 부를 명령 없는 할 일.
         *
         * @param what    할 일의 꼴
         * @param command 부를 명령, 명령이 아니면 null
         * @param args    명령의 인자
         */
        public Press(What what, String command, Map<String, String> args) { this(what, command, args, null); }

        /** 누름이 하는 일의 꼴. {@code COMMAND} 만 명령을 부르고 나머지는 화면이 한다. */
        public enum What { NONE, /** 개발자 옵션의 무선 디버깅 줄을 연다 */ WIRELESS_SETTINGS, COMMAND, OPTIONS, LICENSES, REPORT, SKIP, GUIDE, /** 데스크톱 전용 모드가 끌 앱을 보이는 창 */ ONLY, /** 주사율 창 */ RATES, /** 케이블 안내 */ CABLE_HELP, REFRESH, BACKUP, RESTORE,
            /** 오른쪽 칸을 열거나 닫는다 */ SIDE }

        static Press of(What w) { return new Press(w, null, Map.of()); }
        static Press command(String name, Map<String, String> args) { return new Press(What.COMMAND, name, args); }
    }

    /**
     * 줄을 눌렀을 때 할 일.
     *
     * @param r 누른 줄
     * @return 할 일 (할 일이 없으면 what 이 NONE)
     */
    public static Press press(Row r) {
        Press ubuntu = SettingsUbuntu.press(r);
        if (ubuntu != null) return ubuntu;
        switch (r.tap != null ? r.tap : r.id) {
            case WIRELESS_ON: return Press.command(SET, set(PocketopSettings.WIRELESS_USE, "on"));
            case WIRELESS_ON_PAIR: return new Press(Press.What.COMMAND, SET, set(PocketopSettings.WIRELESS_USE, "on"), PAIR_COMMAND);
            case WIRELESS_SETTINGS: return Press.of(Press.What.WIRELESS_SETTINGS);
            case WIRELESS_IDLE: return Press.of(Press.What.NONE);
            case UPDATE: return Press.command(UPDATE_COMMAND, Map.of());
            case PocketopSettings.MONITOR_HZ: return Press.of(Press.What.RATES);
            case CABLE_HELP: return Press.of(Press.What.CABLE_HELP);
            case PocketopSettings.DEVELOPER: return Press.command(r.on ? "developer_off" : "developer_on", Map.of());
            case LICENSES: return Press.of(Press.What.LICENSES);
            case REPORT: return Press.of(Press.What.REPORT);
            case PocketopSettings.SIDE_COLUMN: return Press.of(Press.What.SIDE);
            case SKIP: return Press.of(Press.What.SKIP);
            case PACER_AGAIN: return Press.command(PACER_COMMAND, Map.of());
            case RATE_RETRY: return Press.command(RETRY_COMMAND, Map.of());
            case PocketopSettings.WIRELESS_USE: case PocketopSettings.AUTO_START: case PocketopSettings.PACESETTER: case PocketopSettings.KEEP_AWAKE: case PocketopSettings.SHELL_INPUT: case PocketopSettings.VIDEO_DECODE:
                return Press.command(SET, set(r.id, r.on ? "off" : "on"));
            case PocketopSettings.PHONE_FILES: return Press.command(r.on ? "phone_files_off" : "phone_files_on", Map.of());   // 켜기는 안드로이드의 권한도 묻는다
            case PAIR: return Press.command(PAIR_COMMAND, Map.of());
            case GUIDE: return Press.of(Press.What.GUIDE);
            default: return Press.of(r.kind == Kind.PICK ? Press.What.OPTIONS : Press.What.NONE);
        }
    }

    /**
     * 누르기 전에 확인 창을 띄울 누름: 데스크탑이 열려 있을 때 '무선 디버깅' 을 끄는 것 (프로그램 수 한도를 풀지 않았으면 데스크톱 앱이 닫힐 수 있다).
     * 데스크탑이 닫혀 있으면 묻지 않는다. 명령({@code settings set})으로 끄는 길에는 창이 없다
     *
     * @param p           줄을 누른 것
     * @param desktopOpen 데스크탑이 열려 있다
     * @return 확인을 받고 부른다
     */
    public static boolean asksFirst(Press p, boolean desktopOpen) {
        return desktopOpen && p.what() == Press.What.COMMAND && SET.equals(p.command()) && set(PocketopSettings.WIRELESS_USE, "off").equals(p.args());
    }

    /**
     * 고른 값을 넣는 명령의 인자 ({@link #SET})
     *
     * @param key   설정 키
     * @param value 넣을 값
     * @return 인자
     */
    public static Map<String, String> set(String key, String value) { return Map.of("key", key, "value", value); }

    public static final String SET = "settings_set";
    private static final String PAIR_COMMAND = "pacesetter_pair", PACER_COMMAND = "pacesetter_apply", RETRY_COMMAND = "monitor_retry", UPDATE_COMMAND = "update_check";
    private static final java.util.Set<String> QUIET = java.util.Set.of(SET, PAIR_COMMAND, PACER_COMMAND, UPDATE_COMMAND);

    /**
     * 잘 된 답을 머리줄에 알리지 않는 명령: 바뀐 것이 줄에 보인다
     *
     * @param command 명령 이름
     * @return 알리지 않으면 참
     */
    public static boolean quiet(String command) { return QUIET.contains(command) || SettingsUbuntu.quiet(command); }

    /**
     * 고를 것이 값이 아니라 할 일인 줄 (고른 표시가 없다)
     *
     * @param id 줄 id
     * @return 할 일이면 참
     */
    public static boolean actions(String id) { return SettingsUbuntu.replace(id); }

    /**
     * 고른 것 ({@link #options}) 으로 부를 명령
     *
     * @param id    줄 id
     * @param value 고른 것의 값
     * @return 할 일
     */
    public static Press choose(String id, String value) {
        Press ubuntu = SettingsUbuntu.choose(id, value);
        return ubuntu != null ? ubuntu : Press.command(SET, set(id, value));
    }

    /**
     * － 나 ＋ 한 칸 (dir -1·1). 끝이면 그 자리다
     *
     * @param key 설정 키 (밀대)
     * @param dir -1 이면 －, 1 이면 ＋
     * @param v   설정 화면의 값 (지금 값을 읽는다)
     * @return {@link #SET} 의 인자
     */
    public static Map<String, String> step(String key, int dir, Values v) {
        PocketopSettings.Slider s = slider(key);
        float to = Math.max(s.min, Math.min(s.max, number(key, v) + dir * s.step));
        // 0.05 씩 더하면 1.0999999 같은 값이 남는다
        return set(key, s.integer ? String.valueOf(Math.round(to)) : String.format(java.util.Locale.ROOT, "%.2f", to));
    }
}
