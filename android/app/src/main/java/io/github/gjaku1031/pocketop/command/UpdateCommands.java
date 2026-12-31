package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 업데이트 명령: 확인·받기는 명령, 설치는 폰. 저장소가 공개라 토큰은 없다 (결정 132).
 * 채널은 설정이다: {@code settings_set updateChannel} (ADR-0039).
 */
public final class UpdateCommands {
    /** 업데이트 일꾼. 운영은 update.Updater (메인 스레드) */
    public interface Port {
        /** @return 지금 상태 여러 줄: 깔린 판, 새 버전·받기·설치 상태 */
        String status();
        /**
         * 최신 릴리스를 확인한다. 끝날 때까지 막는다.
         *
         * @return 확인하지 못했거나 시한 안에 끝나지 않았으면 그 까닭과 상태, 됐으면 null (받는 중·설치 중이라 건너뛴 것도 null)
         * @throws InterruptedException 기다리는 동안 스레드가 끊겼다
         */
        String check() throws InterruptedException;
        /** @return 지금 단계: idle·checking·latest·available·downloading·ready·installing·failed */
        String phase();
        /** @return 받는 중이면 진행률 0~100 */
        int percent();
        /** @return 새 버전의 판 번호 (versionCode), 모르면 0 */
        int newVersion();
        /** @return 새 버전을 깔면 지금 우분투를 쓰지 못하는지. 그런 판은 폰의 허용 창에서만 고른다 */
        boolean strands();
        /** 새 버전 받기를 시작한다 */
        void download();
        /** @return 끊으면 안 되는 긴 일(우분투 설치·백업)이 돌면 그 이름 (부른 스레드의 언어), 없으면 null. 설치하면 앱이 내려가 그 일이 끊긴다 */
        String longWork();
        /** 받아 둔 APK 의 설치를 시작한다: 시스템 설치 확인 창이 필요하다 */
        void install();
        /**
         * 설치 확인 창을 다시 여는 요청을 Pocketop 알림에 세운다 (Pocketop 이 앞에 없으면 확인 창이 저절로 뜨지 못한다).
         *
         * @param version 깔 판의 versionCode
         */
        void askInstall(int version);
        /** 설치가 끝났거나 그만뒀다: 그 요청을 거둔다 */
        void installOver();
    }

    private UpdateCommands() { }

    private static String stranded() { return Texts.get(R.string.update_strands) + "\n" + Texts.get(R.string.update_strands_phone); }

    /**
     * 업데이트 명령을 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 업데이트 일꾼
     * @param jobs 예약한 일 (설치는 Pocketop 을 내리므로 예약한다)
     */
    public static void add(Commands cs, Port port, Jobs jobs) {
        cs.add(Command.of("update_status", Texts.get(R.string.update_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.update_status_desc))
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("update_check", Texts.get(R.string.update_check_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.update_check_desc))
                .body(call -> {
                    String why = port.check();
                    return why == null ? Reply.ok(port.status()) : Reply.fail(why);
                }));
        cs.add(Command.of("update_download", Texts.get(R.string.update_download_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.update_download_desc))
                .task()
                .body(call -> {
                    String ph = port.phase();
                    if (ph.equals("ready")) return Reply.ok(Texts.get(R.string.update_already, port.newVersion()));
                    if (!ph.equals("available")) return Reply.fail(Texts.get(R.string.update_none, port.status()));
                    if (port.strands()) return Reply.fail(stranded());
                    port.download();
                    int last = -1;
                    for (int i = 0; i < 3600; i++) {
                        ph = port.phase();
                        if (!ph.equals("downloading")) break;
                        int pc = port.percent();
                        if (pc != last) { call.progress(Texts.get(R.string.update_downloading, pc)); last = pc; }
                        Thread.sleep(500);
                    }
                    return ph.equals("ready") ? Reply.ok(Texts.get(R.string.update_downloaded, port.newVersion()))
                            : Reply.fail(Texts.get(R.string.update_not_downloaded, port.status()));
                }));
        cs.add(Command.of("update_install", Texts.get(R.string.update_install_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.update_install_desc))
                .scheduled()
                .body(call -> {
                    if (!port.phase().equals("ready")) return Reply.fail(Texts.get(R.string.update_not_ready, port.status()));
                    if (port.strands()) return Reply.fail(stranded());
                    String work = port.longWork();
                    if (work != null) return Reply.fail(Texts.get(R.string.update_after_work, work));
                    int version = port.newVersion();
                    return jobs.schedule(() -> Texts.get(R.string.update_install_title), job -> {
                        // 예약한 뒤 도는 사이에 긴 일이 시작됐을 수 있다
                        String now = Texts.onPhone(port::longWork), english = Texts.inTerminal(port::longWork);
                        if (now != null) throw new Jobs.Failed(() -> Texts.get(R.string.update_after_work, Jobs.both(now, english).get()));
                        // 설치되면 프로세스가 내려가 결과를 적을 수 없다: 다시 뜬 Pocketop 이 제 판을 보고 적는다
                        job.expectVersion(version, () -> Texts.get(R.string.update_waiting, version));
                        port.install();
                        port.askInstall(version);
                        try {
                            for (int i = 0; i < 1300; i++) {   // Updater 가 10분 뒤 세션을 버린다
                                Thread.sleep(500);
                                String ph = port.phase();
                                if (i > 4 && !ph.equals("installing")) throw new Jobs.Failed(() -> Texts.get(R.string.update_not_installed, port.status()));
                            }
                        } finally { port.installOver(); }
                        throw new Jobs.Failed(() -> Texts.get(R.string.update_no_answer, port.status()));
                    });
                }));
    }
}
