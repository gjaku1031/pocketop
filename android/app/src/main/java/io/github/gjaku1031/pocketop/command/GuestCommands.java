package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;

/**
 * 우분투(게스트) 명령 (#301 기능 표 "우분투 갱신 → 오래 걸리는 명령", "우분투 처음 설치·교체 → adb (교체는 예약 + 폰 허용)").
 * 실제 일은 {@code guest.GuestInstall} 이 한다 (프로세스에 하나, 한 번에 한 가지). 처음 설치는 여기 없다: 우분투가 없으면
 * 명령을 부를 게스트도 없다 — 디버그 인텐트 {@code gui "guest base"} 로 한다.
 */
public final class GuestCommands {
    /** 우분투 설치 일꾼. 운영은 guest.GuestInstall */
    public interface Port {
        /** 한 줄 상태: 우분투 판·게스트 판·데스크탑·도는 일 */
        String status();
        /** 갱신(pocketop-guest-setup 다시)을 시작한다. 이미 다른 일이 돌면 false */
        boolean startRefresh();
        /** 데스크탑 설치(2단계)를 시작한다. 이미 다른 일이 돌면 false */
        boolean startDesktop();
        /** 데스크탑 지우기를 시작한다. 이미 다른 일이 돌면 false */
        boolean startDesktopRemove();
        /** Wine 켜기(pocketop-wine-install) / 끄기를 시작한다. 이미 다른 일이 돌면 false */
        boolean startWine();
        boolean startWineRemove();
        /** Windows 프로그램 준비(앞 판에서 켠 Wine 마저 깔기)를 다시 시작한다. 시작하지 못하면 그 까닭, 됐으면 null */
        String startWineFinish();
        /** Windows 프로그램 준비가 붙잡은 데스크톱을 바로 연다 ('나중에'). 붙잡고 있지 않았으면 false */
        boolean wineLater();
        /** 앱의 Wine 이 켜져 있다 */
        boolean hasWine();
        /** 데스크탑을 내린다 / 내린 것을 다시 띄운다 */
        void closeDesktop();
        void reopenDesktop();
        /** 우분투를 만지는 일이 돌고 있으면 그 이름 (백업 포함), 아니면 null */
        String busy();
        boolean installed();
        /** 다시 설치하면 지워지는 우분투가 있다. 망가져서 installed 가 아닌 것도 (지우는 쪽과 같은 기준) */
        boolean replaces();
        boolean hasDesktop();
        /** 데스크탑을 깔 때 적은 패키지 목록이 있어 지울 수 있다 */
        boolean desktopRemovable();
        /** 용량 한 줄 (재는 데 몇 초 걸린다) */
        String size();
        boolean running();
        /** 지금 단계와 진행 (사람이 읽는 글) */
        String step();
        /** 마지막 일이 실패했으면 그 까닭, 아니면 null */
        String error();
        /** 설치 로그의 끝 몇 줄 */
        String logTail(int lines);
        /**
         * 우분투를 새 base 로 갈아 끼우기 시작한다 (1단계 다시). keepHome 이면 /home/ubuntu 를 새 우분투로 옮기고, 아니면 전부 지운다.
         * 시작하지 못하면 그 까닭, 됐으면 null. 게스트 프로그램(이 명령을 부른 쪽 포함)은 모두 멈춘다
         */
        String startReplace(boolean keepHome);
        /** 다시 설치를 멈춘다. 쓰던 우분투를 바꾸기 시작했거나 다시 설치하는 중이 아니면 false */
        boolean stopReplace();
    }

    private GuestCommands() { }

    public static void add(Commands cs, Port port, Jobs jobs, UbuntuFacts facts) {
        cs.add(Command.of("ubuntu_status", Texts.get(R.string.ubuntu_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.ubuntu_status_desc))
                .body(call -> Reply.ok(port.status() + "\n" + port.size() + "\n" + Texts.get(R.string.ubuntu_last_backup, facts.lastBackup()))));
        cs.add(Command.of("ubuntu_refresh", Texts.get(R.string.ubuntu_refresh_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.ubuntu_refresh_desc))
                .optBool("close_desktop", Texts.get(R.string.ubuntu_refresh_arg))
                .task()
                .check(call -> cannot(port, true))
                .body(call -> {
                    boolean close = call.bool("close_desktop", false);
                    if (close) port.closeDesktop();
                    try { return wait(port, call, port.startRefresh(), Texts.get(R.string.ubuntu_refresh_title)); }
                    finally { if (close) port.reopenDesktop(); }
                }));
        cs.add(Command.of("ubuntu_desktop_install", Texts.get(R.string.ubuntu_desktop_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.ubuntu_desktop_desc))
                .task()
                .check(call -> cannot(port, true))
                .body(call -> wait(port, call, port.startDesktop(), Texts.get(R.string.ubuntu_desktop_title))));
        cs.add(Command.of("ubuntu_desktop_remove", Texts.get(R.string.ubuntu_desktop_remove_title))
                .desc(Texts.get(R.string.ubuntu_desktop_remove_desc))
                .dangerous()
                .scheduled()
                .check(call -> {
                    String why = cannot(port, true);
                    if (why != null) return why;
                    if (!port.hasDesktop() && !port.desktopRemovable()) return Texts.get(R.string.ubuntu_no_desktop);
                    return port.desktopRemovable() ? null : Texts.get(R.string.ubuntu_desktop_old);
                })
                .warn(call -> Texts.get(R.string.ubuntu_desktop_remove_warn) + closes(facts))
                .body(call -> jobs.schedule(Texts.get(R.string.ubuntu_desktop_remove_title), job -> {
                    port.closeDesktop();
                    try { return finish(port, job, port.startDesktopRemove() ? null : Texts.get(R.string.ubuntu_busy, port.status())); }
                    finally { port.reopenDesktop(); }
                })));
        cs.add(Command.of("ubuntu_wine_on", Texts.get(R.string.wine_on_title)).grade(Grade.DEVELOPER).cli("wine on")
                .desc(Texts.get(R.string.wine_on_desc))
                .task()
                .check(call -> {
                    String why = cannot(port, true);
                    return why != null ? why : port.hasDesktop() ? null : Texts.get(R.string.ubuntu_no_desktop);
                })
                .body(call -> wait(port, call, port.startWine(), Texts.get(R.string.wine_on_title))));
        cs.add(Command.of("ubuntu_wine_off", Texts.get(R.string.wine_off_title)).cli("wine off")
                .desc(Texts.get(R.string.wine_off_desc))
                .dangerous()
                .task()
                .check(call -> {
                    String why = cannot(port, true);
                    return why != null ? why : port.hasWine() ? null : Texts.get(R.string.wine_is_off);
                })
                .warn(call -> Texts.get(R.string.wine_off_warn))
                .body(call -> wait(port, call, port.startWineRemove(), Texts.get(R.string.wine_off_title))));
        cs.add(Command.of("ubuntu_wine_finish", Texts.get(R.string.cmd_wine_finish_title)).grade(Grade.DEVELOPER).cli("wine finish")
                .desc(Texts.get(R.string.cmd_wine_finish_desc))
                .task()
                .check(call -> cannot(port, true))
                .body(call -> {
                    String why = port.startWineFinish();
                    if (why != null) return Reply.fail(Texts.get(R.string.cmd_wine_finish_title) + ": " + why);
                    return wait(port, call, true, Texts.get(R.string.cmd_wine_finish_title));
                }));
        cs.add(Command.of("ubuntu_wine_later", Texts.get(R.string.cmd_wine_later_title)).grade(Grade.DEVELOPER).cli("wine later")
                .desc(Texts.get(R.string.cmd_wine_later_desc))
                .body(call -> port.wineLater() ? Reply.ok(Texts.get(R.string.cmd_wine_later_done)) : Reply.fail(Texts.get(R.string.cmd_wine_later_none))));
        cs.add(Command.of("ubuntu_replace", Texts.get(R.string.ubuntu_replace_title))
                .desc(Texts.get(R.string.ubuntu_replace_desc))
                .bool("keep_home", Texts.get(R.string.ubuntu_replace_arg))
                .dangerous()
                .scheduled()
                .check(call -> cannot(port, false))
                .warn(call -> !port.replaces() ? Texts.get(R.string.ubuntu_replace_warn_none)
                        : Texts.get(call.bool("keep_home", true) ? R.string.ubuntu_replace_warn_keep : R.string.ubuntu_replace_warn_wipe, facts.lastBackup()) + closes(facts))
                .body(call -> {
                    boolean keep = call.bool("keep_home", true);
                    String title = keep ? Texts.get(R.string.ubuntu_reinstall) : Texts.get(R.string.ubuntu_reset);
                    return jobs.schedule(title, job -> {
                        return finish(port, job, port.startReplace(keep));
                    });
                }));
        cs.add(Command.of("ubuntu_replace_stop", Texts.get(R.string.ubuntu_replace_stop_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.ubuntu_replace_stop_desc))
                .body(call -> port.stopReplace() ? Reply.ok(Texts.get(R.string.ubuntu_replace_stopping)) : Reply.fail(Texts.get(R.string.ubuntu_replace_no_stop))));
    }

    /** 지금 할 수 없는 까닭. 할 수 있으면 null */
    private static String cannot(Port port, boolean needsUbuntu) {
        if (needsUbuntu && !port.installed()) return Texts.get(R.string.install_need_ubuntu);
        String busy = port.busy();
        return busy == null ? null : Texts.get(R.string.ubuntu_work_busy, busy);
    }

    private static String closes(UbuntuFacts facts) { return facts.monitorOpen() ? "\n" + Texts.get(R.string.ubuntu_closes) : ""; }

    /** 예약한 일에서: 시작하지 못했으면(refused) 그 까닭으로 실패하고, 시작했으면 끝날 때까지 진행을 적는다 */
    private static String finish(Port port, Jobs.Job job, String refused) throws ShownFailure, InterruptedException {
        if (refused != null) throw new ShownFailure(refused);
        String last = "";
        while (port.running()) {
            String s = port.step();
            if (!s.equals(last)) { job.note(s); last = s; }
            Thread.sleep(1000);
        }
        String err = port.error();
        if (err != null) throw new ShownFailure(err);
        return port.status();
    }

    /** 시작한 일이 끝날 때까지 진행을 알리며 기다린다 */
    private static Reply wait(Port port, Call call, boolean started, String what) throws InterruptedException, IOException {
        if (!started) return Reply.fail(what + ": " + Texts.get(R.string.ubuntu_busy, port.status()));
        String last = "";
        while (port.running()) {
            String s = port.step();
            if (!s.equals(last)) { call.progress(what + ": " + s); last = s; }
            // 부른 쪽이 끊겨도 멈추지 않는다: 게스트 스크립트(apt·dpkg)는 중간에 끊으면 잠금이 남는다
            Thread.sleep(500);
        }
        String err = port.error();
        if (err != null) return Reply.fail(Texts.get(R.string.ubuntu_failed, what, err, port.logTail(15)));
        return Reply.ok(Texts.get(R.string.ubuntu_done, what, call.byHand() ? "" : port.status()).trim());
    }
}
