package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;

/**
 * 우분투(게스트) 명령 (#301 기능 표 "우분투 갱신 → MCP Task", "우분투 처음 설치·교체 → adb (교체는 MCP 예약 + 폰 허용)").
 * 실제 일은 {@code guest.GuestInstall} 이 한다 (프로세스에 하나, 한 번에 한 가지). 처음 설치는 여기 없다: 우분투가 없으면
 * MCP 를 부를 게스트도 없다 — 디버그 인텐트 {@code gui "guest base"} 로 한다.
 */
public final class GuestCommands {
    /** 우분투 설치 일꾼. 운영은 guest.GuestInstall */
    public interface Port {
        /** 한 줄 상태: 우분투 판·게스트 판·데스크탑·도는 일 */
        String status();
        /** 갱신(deck-guest-setup 다시)을 시작한다. 이미 다른 일이 돌면 false */
        boolean startRefresh();
        /** 데스크탑 설치(2단계)를 시작한다. 이미 다른 일이 돌면 false */
        boolean startDesktop();
        boolean running();
        /** 지금 단계와 진행 (사람이 읽는 글) */
        String step();
        /** 마지막 일이 실패했으면 그 까닭, 아니면 null */
        String error();
        /** 설치 로그의 끝 몇 줄 */
        String logTail(int lines);
        /**
         * 우분투를 새 base 로 갈아 끼우기 시작한다 (1단계 다시). keepHome 이면 /home/ubuntu 를 새 우분투로 옮기고, 아니면 전부 지운다.
         * 시작하지 못하면 그 까닭, 됐으면 null. 게스트 프로그램(이 명령을 부른 Claude 포함)은 모두 멈춘다
         */
        String startReplace(boolean keepHome);
    }

    private GuestCommands() { }

    public static void add(Commands cs, Port port, Jobs jobs) {
        cs.add(Command.of("ubuntu_status", Texts.get(R.string.ubuntu_status_title))
                .desc(Texts.get(R.string.ubuntu_status_desc))
                .readOnly()
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("ubuntu_refresh", Texts.get(R.string.ubuntu_refresh_title))
                .desc(Texts.get(R.string.ubuntu_refresh_desc))
                .task()
                .body(call -> wait(port, call, port.startRefresh(), Texts.get(R.string.ubuntu_refresh_title))));
        cs.add(Command.of("ubuntu_desktop_install", Texts.get(R.string.ubuntu_desktop_title))
                .desc(Texts.get(R.string.ubuntu_desktop_desc))
                .task()
                .body(call -> wait(port, call, port.startDesktop(), Texts.get(R.string.ubuntu_desktop_title))));
        cs.add(Command.of("ubuntu_replace", Texts.get(R.string.ubuntu_replace_title))
                .desc(Texts.get(R.string.ubuntu_replace_desc))
                .bool("keep_home", Texts.get(R.string.ubuntu_replace_arg))
                .dangerous()
                .scheduled()
                .body(call -> {
                    boolean keep = call.bool("keep_home", true);
                    String title = keep ? Texts.get(R.string.ubuntu_reinstall) : Texts.get(R.string.ubuntu_reset);
                    return jobs.schedule(title, job -> {
                        String refused = port.startReplace(keep);
                        if (refused != null) throw new io.github.gjaku1031.pocketop.failure.ShownFailure(refused);
                        String last = "";
                        while (port.running()) {
                            String s = port.step();
                            if (!s.equals(last)) { job.note(s); last = s; }
                            Thread.sleep(1000);
                        }
                        String err = port.error();
                        if (err != null) throw new io.github.gjaku1031.pocketop.failure.ShownFailure(err);
                        return port.status();
                    });
                }));
    }

    /** 시작한 일이 끝날 때까지 진행을 알리며 기다린다 */
    private static Reply wait(Port port, Call call, boolean started, String what) throws InterruptedException, IOException {
        if (!started) return Reply.fail(what + ": " + Texts.get(R.string.ubuntu_busy, port.status()));
        String last = "";
        while (port.running()) {
            String s = port.step();
            if (!s.equals(last)) { call.progress(what + ": " + s); last = s; }
            // 그만두라고 해도 멈추지 않는다: 게스트 스크립트(apt·dpkg)는 중간에 끊으면 잠금이 남는다. 끝까지 두고 기다림만 그만둔다
            if (call.cancelled()) return Reply.fail(Texts.get(R.string.ubuntu_wait_stopped, what));
            Thread.sleep(500);
        }
        String err = port.error();
        if (err != null) return Reply.fail(Texts.get(R.string.ubuntu_failed, what, err, port.logTail(15)));
        return Reply.ok(Texts.get(R.string.ubuntu_done, what, port.status()));
    }
}
