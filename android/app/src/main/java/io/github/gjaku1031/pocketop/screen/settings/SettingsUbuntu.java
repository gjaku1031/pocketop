package io.github.gjaku1031.pocketop.screen.settings;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly;
import io.github.gjaku1031.pocketop.cpulimit.CpuChoice;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Kind;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Option;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Press;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage.Row;
import io.github.gjaku1031.pocketop.guest.GuestSize;
import io.github.gjaku1031.pocketop.guest.InstallCut;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 설정의 우분투 묶음: 무엇을 보이고 누르면 어느 명령을 부르는지. 안드로이드 클래스를 쓰지 않는다 (단위 시험) */
public final class SettingsUbuntu {
    private SettingsUbuntu() { }

    /**
     * 화면이 읽는 우분투의 지금.
     * @param version     "26.04.1" 같은 판. 모르면 빈 글
     * @param old         적용된 게스트 판이 이 앱이 바라는 것보다 낮다 (1단계가 끊긴 것 포함)
     * @param desktop     데스크탑 파일이 있다, desktopDone 끝까지 깔렸다
     * @param doing       지금 도는 일과 진행 한 줄 (없으면 null)
     * @param stoppable   지금 도는 일이 다시 설치이고 아직 멈출 수 있다 (쓰던 우분투를 바꾸기 전)
     * @param failed      마지막 일이 실패한 까닭 (없으면 null)
     * @param size        잰 용량 (아직 재는 중이면 null)
     * @param lastBackup  "3일 전"
     * @param later       종료할 때 하기로 한 명령 (없으면 null)
     * @param videoDecode 이 폰에서 영상 하드웨어 해독을 확인했다: 아니면 스위치 대신 그렇다는 줄만
     * @param videoNote   켰지만 아직 쓰지 못하는 이유나 진행 (없으면 null)
     * @param inVm        우분투가 가상 머신에서 도는 판 ({@link UbuntuSetup#inVm}): 데스크탑을 따로 깔거나 지우지 않고, 덜 깔린 것은 마저 깐다
     * @param only        데스크톱 전용 모드. 이 판에 없으면 null
     * @param cut         멈춰 있는 설치. 없으면 null
     * @param cpu         CPU 성능. 이 폰이나 이 판에 없으면 null
     */
    public record Ubuntu(boolean installed, String version, int rev, boolean old, boolean desktop, boolean desktopDone, boolean desktopRemovable,
                  String doing, boolean stoppable, String failed, GuestSize size, String lastBackup, String later,
                  boolean videoDecode, UbuntuSetup.Note videoNote, boolean inVm, DesktopOnly.Look only, InstallCut cut, CpuChoice.Look cpu) {
        Ubuntu(boolean installed, String version, int rev, boolean old, boolean desktop, boolean desktopDone, boolean desktopRemovable,
               String doing, boolean stoppable, String failed, GuestSize size, String lastBackup, String later) {
            this(installed, version, rev, old, desktop, desktopDone, desktopRemovable, doing, stoppable, failed, size, lastBackup, later, false, null, false);
        }

        Ubuntu(boolean installed, String version, int rev, boolean old, boolean desktop, boolean desktopDone, boolean desktopRemovable,
               String doing, boolean stoppable, String failed, GuestSize size, String lastBackup, String later,
               boolean videoDecode, UbuntuSetup.Note videoNote, boolean inVm) {
            this(installed, version, rev, old, desktop, desktopDone, desktopRemovable, doing, stoppable, failed, size, lastBackup, later, videoDecode, videoNote, inVm, null);
        }

        Ubuntu(boolean installed, String version, int rev, boolean old, boolean desktop, boolean desktopDone, boolean desktopRemovable,
               String doing, boolean stoppable, String failed, GuestSize size, String lastBackup, String later,
               boolean videoDecode, UbuntuSetup.Note videoNote, boolean inVm, DesktopOnly.Look only) {
            this(installed, version, rev, old, desktop, desktopDone, desktopRemovable, doing, stoppable, failed, size, lastBackup, later, videoDecode, videoNote, inVm, only, null);
        }

        Ubuntu(boolean installed, String version, int rev, boolean old, boolean desktop, boolean desktopDone, boolean desktopRemovable,
               String doing, boolean stoppable, String failed, GuestSize size, String lastBackup, String later,
               boolean videoDecode, UbuntuSetup.Note videoNote, boolean inVm, DesktopOnly.Look only, InstallCut cut) {
            this(installed, version, rev, old, desktop, desktopDone, desktopRemovable, doing, stoppable, failed, size, lastBackup, later, videoDecode, videoNote, inVm, only, cut, null);
        }

        public static final Ubuntu NONE = new Ubuntu(false, "", 0, false, false, false, false, null, false, null, null, "", null);
    }

    public static final String REFRESH = "ubuntu_refresh", RESTORE = "backup_import", DESKTOP = "ubuntu_desktop_install";
    private static final String DOING = "ubuntu_doing", FAILED = "ubuntu_failed", STATE = "ubuntu_state",
            DESKTOP_REMOVE = "ubuntu_desktop_remove", BACKUP = "backup_export", REPLACE = "ubuntu_replace",
            STOP = "ubuntu_replace_stop", INSTALL = "ubuntu_install", SIZE = "ubuntu_size", ONLY = "desktop_only", ONLY_APPS = "desktop_only_apps", CPU = "cpu_set", CPU_COOL = "cool", CPU_NORMAL = "normal";

    static List<Row> rows(Ubuntu u) {
        List<Row> out = new ArrayList<>();
        if (u.doing != null) out.add(new Row(DOING, Kind.INFO, Texts.get(R.string.settings_ubuntu_doing), u.doing, null, false).explain(Texts.get(R.string.settings_ubuntu_doing_sub)));
        if (u.doing != null && u.stoppable)
            out.add(new Row(STOP, Kind.RUN, Texts.get(R.string.settings_ubuntu_stop), null, u.installed ? Texts.get(R.string.settings_ubuntu_stop_sub) : null, false));
        if (u.doing == null && u.failed != null) out.add(new Row(FAILED, Kind.INFO, Texts.get(R.string.settings_ubuntu_failed), u.failed, null, false));
        boolean cut = u.inVm && u.old;
        out.add(new Row(STATE, Kind.INFO, Texts.get(R.string.settings_group_ubuntu),
                !u.installed ? Texts.get(R.string.install_missing) : cut ? u.cut != null && !u.cut.stopped() ? u.cut.title() : Texts.get(R.string.install_interrupted) : ("Ubuntu " + u.version).trim(),
                u.installed && !u.inVm ? Texts.get(R.string.settings_ubuntu_rev, u.rev) : cut && u.cut != null && !u.cut.note().isEmpty() ? u.cut.note() : null, false));
        if (u.inVm) {
            if (cut && u.doing == null) out.add(new Row(DESKTOP, Kind.RUN, Texts.get(R.string.guide_ubuntu_continue), null, Texts.get(R.string.settings_ubuntu_desktop_sub), false));
        } else if (u.installed) {
            out.add(new Row(REFRESH, Kind.RUN, Texts.get(R.string.ubuntu_refresh_title), later(u, REFRESH, Texts.get(u.old ? R.string.settings_ubuntu_old : R.string.settings_ubuntu_fresh)),
                    null, false).explain(Texts.get(R.string.settings_ubuntu_refresh_sub)));
            if (!u.desktopDone)
                out.add(new Row(DESKTOP, Kind.RUN, Texts.get(R.string.ubuntu_desktop_title), u.desktop && u.doing == null ? Texts.get(R.string.settings_ubuntu_cut) : null, Texts.get(R.string.settings_ubuntu_desktop_sub), false)
                        .explain(Texts.get(R.string.ubuntu_desktop_desc)));   // Wine 이 함께 깔린다는 것과 쓰는 양은 ⓘ 에
            // Wine 은 데스크탑의 일부다: 스위치가 없다 (메인 결정 12-20). 데스크탑을 지우면 함께 지운다
            if (u.desktopDone || u.desktopRemovable)
                out.add(new Row(DESKTOP_REMOVE, Kind.RUN, Texts.get(R.string.ubuntu_desktop_remove_title), null, null, false).explain(Texts.get(R.string.settings_ubuntu_desktop_remove_sub)));
        }
        // 켤 때는 끌 앱을 먼저 보인다: 꺼진 스위치도 줄과 같이 창을 연다
        if (u.only != null) out.add(new Row(ONLY, Kind.SWITCH, Texts.get(R.string.only_title), null, u.only.sub() == null ? Texts.get(R.string.only_sub) : u.only.sub(), u.only.on(),
                Texts.get(R.string.only_info), null, ONLY_APPS));
        if (u.cpu != null) out.add(new Row(CPU, Kind.PICK, Texts.get(R.string.cpu_title), Texts.get(u.cpu.cool() ? R.string.cpu_cool : R.string.cpu_normal), u.cpu.sub(), false).explain(Texts.get(R.string.cpu_info)));
        out.add(new Row(BACKUP, Kind.RUN, Texts.get(R.string.settings_ubuntu_backup), Texts.get(R.string.ubuntu_last_backup, u.lastBackup), null, false).explain(Texts.get(R.string.settings_ubuntu_backup_sub)));
        out.add(new Row(RESTORE, Kind.RUN, Texts.get(R.string.settings_ubuntu_restore), later(u, RESTORE, null), Texts.get(R.string.settings_ubuntu_restore_sub), false));
        if (u.installed) out.add(new Row(REPLACE, Kind.PICK, Texts.get(R.string.settings_ubuntu_replace), null, Texts.get(R.string.settings_ubuntu_replace_sub), false));
        else out.add(new Row(INSTALL, Kind.RUN, Texts.get(R.string.job_name_base), null, Texts.get(R.string.settings_ubuntu_install_sub), false));
        out.add(new Row(SIZE, Kind.INFO, Texts.get(R.string.settings_ubuntu_size), u.size == null ? Texts.get(R.string.settings_ubuntu_measuring) : u.size.text(), null, false));
        return out;
    }

    private static String later(Ubuntu u, String command, String value) { return command.equals(u.later) ? Texts.get(R.string.settings_ubuntu_later) : value; }

    /** 이 묶음의 줄이 아니면 null */
    static Press press(Row r) {
        if (ONLY_APPS.equals(r.tap())) return Press.of(Press.What.ONLY);
        switch (r.id()) {
            case ONLY: return Press.command("only_off", Map.of());
            case REFRESH: return Press.of(Press.What.REFRESH);
            case BACKUP: return Press.of(Press.What.BACKUP);
            case RESTORE: return Press.of(Press.What.RESTORE);
            case DESKTOP: case DESKTOP_REMOVE: case STOP: return Press.command(r.id(), Map.of());
            case INSTALL: return choose("true");
            default: return null;
        }
    }

    /** 이 묶음의 고르는 줄에서 고를 것. 이 묶음의 줄이 아니면 null */
    static List<Option> options(String row, Ubuntu u) {
        if (row.equals(CPU)) {
            boolean cool = u.cpu != null && u.cpu.cool();
            return List.of(new Option(CPU_NORMAL, Texts.get(R.string.cpu_normal), !cool), new Option(CPU_COOL, Texts.get(R.string.cpu_cool_option), cool));
        }
        return !row.equals(REPLACE) ? null : List.of(new Option("true", Texts.get(R.string.settings_ubuntu_keep_home), false), new Option("false", Texts.get(R.string.settings_ubuntu_wipe), false));
    }

    static boolean replace(String row) { return row.equals(REPLACE); }

    /** 이 묶음의 고르는 줄에서 고른 것 → 명령. 이 묶음의 줄이 아니면 null */
    static Press choose(String row, String value) { return row.equals(CPU) ? Press.command(CPU, Map.of("mode", value)) : row.equals(REPLACE) ? choose(value) : null; }

    /** 고른 것 → 다시 설치 명령 */
    private static Press choose(String keepHome) { return Press.command(REPLACE, Map.of("keep_home", keepHome)); }

    /**
     * 갱신의 인자. 데스크탑이 떠 있으면 내리고 한다 (결정 71)
     *
     * @param desktopOpen 데스크탑이 떠 있으면 참
     * @return 갱신 명령의 인자
     */
    public static Map<String, String> refresh(boolean desktopOpen) { return desktopOpen ? Map.of("close_desktop", "true") : Map.of(); }

    /** 예약한 일의 답('예약했어요')은 이 화면에 진행이 보이므로 알리지 않는다 */
    static boolean quiet(String command) { return command.equals(REPLACE) || command.equals(RESTORE) || command.equals(DESKTOP_REMOVE); }
}
