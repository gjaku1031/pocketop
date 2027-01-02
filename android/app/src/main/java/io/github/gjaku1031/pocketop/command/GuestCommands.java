package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestRun;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Job;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Plan;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;

/**
 * 우분투(게스트) 명령: 갱신은 오래 걸리는 명령, 다시 설치(교체)는 예약 + 폰 허용.
 * 실제 일은 {@code guest.UbuntuSetup} 이 한다 (프로세스에 하나, 한 번에 한 가지). 처음 설치는 여기 없다: 우분투가 없으면
 * 명령을 부를 게스트도 없다 — 디버그 인텐트 {@code debug guest base} 로 한다.
 */
public final class GuestCommands {
    /** 우분투 설치 일꾼. 운영은 guest.UbuntuSetup */
    public interface Port {
        /** @return 한 줄 상태: 우분투 판·게스트 판·데스크탑·도는 일 */
        String status();
        /**
         * 갱신(pocketop-guest-setup 다시)을 시작한다. 일은 뒤에서 돈다.
         *
         * @param agreed 사람이 허락한 것 ({@link #plan})
         * @return 시작한 일, 또는 시작하지 못한 까닭이 든 것
         */
        GuestRun startRefresh(Plan agreed);
        /**
         * 데스크탑 설치(2단계)를 시작한다.
         *
         * @param agreed 사람이 허락한 것 ({@link #plan})
         * @return 시작한 일, 또는 시작하지 못한 까닭이 든 것
         */
        GuestRun startDesktop(Plan agreed);
        /**
         * 데스크탑 지우기를 시작한다.
         *
         * @return 시작한 일, 또는 시작하지 못한 까닭이 든 것
         */
        GuestRun startDesktopRemove();
        /**
         * Windows 프로그램 준비(앞 판에서 켠 Wine 마저 깔기)를 다시 시작한다.
         *
         * @return 시작한 일, 또는 시작하지 못한 까닭이 든 것
         */
        GuestRun startWineFinish();
        /**
         * Windows 프로그램 준비가 붙잡은 데스크톱을 바로 연다 ('나중에').
         *
         * @return 열었으면 true, 붙잡고 있지 않았으면 false
         */
        boolean wineLater();
        /** 데스크탑을 내린다 (우분투를 만지는 일 앞에) */
        void closeDesktop();
        /** 내린 데스크탑을 다시 띄운다 */
        void reopenDesktop();
        /** @return 영상 하드웨어 해독의 지금: 꺼짐·받는 중·준비됨·이 폰에서 안 되는 이유. 가상 머신 판은 요즘 푼 영상도 줄마다 하나. 뒷 스레드에서 부른다 */
        String videoDecode();
        /** @return 우분투를 만지는 일이 돌고 있으면 그 이름 (백업 포함), 아니면 null */
        String busy();
        /** @return 지금 도는 우분투 설치. 설치를 시킨 명령은 이것에 붙어 끝을 본다. 없거나, 일마다 하는 것이 다른 판이면 null */
        default GuestRun installing() { return null; }
        /** @return 우분투가 깔려 있어 게스트 프로그램을 띄울 수 있는가 */
        boolean installed();
        /**
         * 지금 시작하면 무엇이 지워지고 무엇으로 받는가. 망가져서 installed 가 아닌 것도 본다 (지우는 쪽과 같은 기준).
         *
         * @param j        할 일
         * @param keepHome 다시 설치에서 홈을 남기는지
         * @return 허용 창에 보일 것
         */
        Plan plan(Job j, boolean keepHome);
        /** @return 우분투를 깔기 전에 풀어야 할 것이나 이 폰에서 안 되는 까닭 ({@code UbuntuSetup.before}). 없으면 null */
        String before();
        /** @return 우분투가 가상 머신에서 도는 판인가 */
        boolean inVm();
        /** @return 데스크탑(2단계)이 깔려 있는가 */
        boolean hasDesktop();
        /** @return 데스크탑을 깔 때 적은 패키지 목록이 있어 지울 수 있는가 */
        boolean desktopRemovable();
        /** @return 용량 한 줄 (재는 데 몇 초 걸린다: 뒷 스레드에서 부른다) */
        String size();
        /** @return 지금 단계와 진행 (사람이 읽는 글) */
        String step();
        /**
         * 우분투를 새 base 로 갈아 끼우기 시작한다 (1단계 다시). 게스트 프로그램(이 명령을 부른 쪽 포함)은 모두 멈춘다.
         *
         * @param keepHome true 면 /home/ubuntu 를 새 우분투로 옮기고, false 면 전부 지운다
         * @param agreed   사람이 허락한 것 ({@link #plan})
         * @return 시작한 일, 또는 시작하지 못한 까닭이 든 것
         */
        GuestRun startReplace(boolean keepHome, Plan agreed);
        /**
         * 다시 설치를 멈춘다.
         *
         * @return 멈췄으면 true. 쓰던 우분투를 바꾸기 시작했거나 다시 설치하는 중이 아니면 false
         */
        boolean stopReplace();
    }

    private GuestCommands() { }

    /**
     * 우분투 명령(상태·갱신·데스크탑 설치·지우기·다시 설치 …)을 넣는다.
     *
     * @param cs    넣을 명령 코어
     * @param port  우분투 설치 일꾼
     * @param jobs  예약한 일 (다시 설치는 부른 게스트를 멈추므로 예약한다)
     * @param facts 허용 창에 보일 사실 (마지막 백업, 모니터가 열려 있는지)
     */
    public static void add(Commands cs, Port port, Jobs jobs, UbuntuFacts facts) {
        cs.add(Command.of("ubuntu_status", Texts.get(R.string.ubuntu_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.ubuntu_status_desc))
                .body(call -> Reply.ok(port.status() + "\n" + port.size() + "\n" + Texts.get(R.string.ubuntu_last_backup, facts.lastBackup()))));
        cs.add(Command.of("ubuntu_refresh", Texts.get(R.string.ubuntu_refresh_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.ubuntu_refresh_desc))
                .optBool("close_desktop", Texts.get(R.string.ubuntu_refresh_arg))
                .task()
                .check(call -> planned(port, call, Job.REFRESH, true, true))
                .asksWhen(call -> plan(call).asks())
                .warn(call -> warning(plan(call), facts))
                .body(call -> {
                    boolean close = call.bool("close_desktop", false);
                    if (close) port.closeDesktop();
                    try { return wait(port, call, port.startRefresh(plan(call)), Texts.get(R.string.ubuntu_refresh_title)); }
                    finally { if (close) port.reopenDesktop(); }
                }));
        cs.add(Command.of("ubuntu_desktop_install", Texts.get(R.string.ubuntu_desktop_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.ubuntu_desktop_desc))
                .task()
                .check(call -> {
                    // 끊긴 설치를 앱이 스스로 잇고 있으면 시키려던 바로 그 일이다: 거절하지 않고 그것의 끝을 기다린다
                    GuestRun now = port.installing();
                    if (now == null) return planned(port, call, Job.DESKTOP, true, true);
                    call.keep(now);
                    return null;
                })
                .asksWhen(call -> !(call.kept() instanceof GuestRun) && plan(call).asks())
                .warn(call -> warning(plan(call), facts))
                .body(call -> wait(port, call, call.kept() instanceof GuestRun now ? now : port.startDesktop(plan(call)), Texts.get(R.string.ubuntu_desktop_title))));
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
                .body(call -> jobs.schedule(() -> Texts.get(R.string.ubuntu_desktop_remove_title), job -> {
                    port.closeDesktop();
                    try { return finish(port, job, port.startDesktopRemove()); }
                    finally { port.reopenDesktop(); }
                })));
        EngineCommands.add(cs, port);
        cs.add(Command.of("ubuntu_replace", Texts.get(R.string.ubuntu_replace_title))
                .desc(Texts.get(R.string.ubuntu_replace_desc))
                .bool("keep_home", Texts.get(R.string.ubuntu_replace_arg))
                .dangerous()
                .scheduled()
                .check(call -> planned(port, call, Job.BASE, call.bool("keep_home", true), false))
                .warn(call -> warning(plan(call), facts))
                .body(call -> {
                    boolean keep = call.bool("keep_home", true);
                    Plan agreed = plan(call);
                    // 예약한 뒤의 실패는 알림으로만 닿는다: 허락을 기다리는 동안 이미 바뀌었으면 지금 답한다
                    Plan now = port.plan(Job.BASE, keep);
                    if (port.inVm() && !agreed.covers(now)) {
                        android.util.Log.w(Commands.TAG, "허락한 것과 달라 시작하지 않음: " + agreed + " → " + now);
                        return Reply.fail(Texts.get(R.string.ubuntu_plan_changed));
                    }
                    Reply r = jobs.schedule(() -> keep ? Texts.get(R.string.ubuntu_reinstall) : Texts.get(R.string.ubuntu_reset),
                            job -> finish(port, job, port.startReplace(keep, agreed)));
                    return r.error || !port.inVm() ? r : Reply.ok(r.text + "\n" + warning(agreed, facts));
                }));
        cs.add(Command.of("ubuntu_replace_stop", Texts.get(R.string.ubuntu_replace_stop_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.ubuntu_replace_stop_desc))
                .body(call -> port.stopReplace() ? Reply.ok(Texts.get(R.string.ubuntu_replace_stopping)) : Reply.fail(Texts.get(R.string.ubuntu_replace_no_stop))));
    }

    /** 영상 하드웨어 해독의 지금. 두 판이 같은 명령을 쓴다. 넣는 차례가 판마다 달라 {@code EngineCommands} 가 부른다 */
    static void videoDecode(Commands cs, Port port) {
        cs.add(Command.of("video_decode_status", Texts.get(R.string.cmd_video_decode_title)).grade(Grade.ALWAYS).cli("video-decode status")
                .desc(Texts.get(R.string.cmd_video_decode_desc))
                .body(call -> Reply.ok(port.videoDecode())));
    }

    /** 지금 할 수 없는 까닭. 할 수 있으면 null */
    static String cannot(Port port, boolean needsUbuntu) {
        if (needsUbuntu && !port.installed()) return Texts.get(R.string.install_need_ubuntu);
        String busy = port.busy();
        return busy == null ? null : Texts.get(R.string.ubuntu_work_busy, busy);
    }

    /** 할 수 있으면 지금 일어날 일을 적어 둔다: 허용 창과 실행이 같은 것을 본다 */
    private static String planned(Port port, Call call, Job j, boolean keepHome, boolean needsUbuntu) {
        String why = cannot(port, needsUbuntu);
        if (why == null) why = port.before();   // 받아도 된다고 허락한 뒤에 안 된다고 하지 않게
        if (why == null) call.keep(port.plan(j, keepHome));
        return why;
    }

    private static Plan plan(Call call) { return (Plan) call.kept(); }

    /** 허용 창의 글: 지워지는 것과, 모바일 데이터로 받는 것 */
    private static String warning(Plan p, UbuntuFacts facts) {
        String text = switch (p.loss()) {
            case NONE -> Texts.get(R.string.ubuntu_replace_warn_none);
            case SYSTEM -> Texts.get(R.string.ubuntu_replace_warn_keep, facts.lastBackup()) + closes(facts);
            case HOME -> Texts.get(R.string.ubuntu_replace_warn_wipe, facts.lastBackup()) + closes(facts);
        };
        return p.metered() > 0 ? text + "\n" + Texts.get(R.string.ubuntu_warn_metered, p.metered() >> 20) : text;
    }

    private static String closes(UbuntuFacts facts) { return facts.monitorOpen() ? "\n" + Texts.get(R.string.ubuntu_closes) : ""; }

    /**
     * 예약한 일에서: 시작하지 못했으면 그 까닭으로 실패하고, 시작했으면 그 일이 끝날 때까지 진행을 적는다.
     * 진행·끝·실패 글은 읽는 쪽의 언어로 다시 꺼낼 수 있게 넘긴다 (폰 머리줄은 폰의 언어, pocketop status 는 영어: 결정 128).
     */
    private static String finish(Port port, Jobs.Job job, GuestRun run) throws Jobs.Failed, InterruptedException {
        String last = "";
        while (run.running()) {
            String s = port.step();
            if (!s.equals(last)) { job.note(port::step); last = s; }
            Thread.sleep(1000);
        }
        if (run.failure() != null) throw new Jobs.Failed(run.failure());
        job.done(port::status);
        return null;
    }


    /** 시작한 일이 끝날 때까지 진행을 알리며 기다린다 */
    static Reply wait(Port port, Call call, GuestRun run, String what) throws InterruptedException, IOException {
        if (run.refused() != null) return Reply.fail(what + ": " + run.refused().get());
        String last = "";
        while (run.running()) {
            String s = port.step();
            if (!s.equals(last)) { call.progress(what + ": " + s); last = s; }
            // 부른 쪽이 끊겨도 멈추지 않는다: 게스트 스크립트(apt·dpkg)는 중간에 끊으면 잠금이 남는다
            Thread.sleep(500);
        }
        if (run.failure() != null) return Reply.fail(Texts.get(R.string.ubuntu_failed, what, run.failure().get(), run.logTail(15)));
        return Reply.ok(Texts.get(R.string.ubuntu_done, what, call.byHand() ? "" : port.status()).trim());
    }
}
