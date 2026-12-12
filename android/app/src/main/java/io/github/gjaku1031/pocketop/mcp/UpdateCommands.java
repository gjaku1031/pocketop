package io.github.gjaku1031.pocketop.mcp;

import java.io.IOException;

/**
 * 업데이트 명령 (#301 기능 표 "업데이트 확인·받기·채널 → MCP / 설치는 폰 알림", "업데이트 토큰 → 폰 알림 답장").
 * 토큰은 MCP 인자로 받지 않는다: {@code update_token_set} 이 폰 알림의 답장 칸으로 받아 Deck 안에서만 저장한다 (ADR-0013 개정).
 * 토큰 지우기는 위험한 명령이다 (폰 알림 '허용' 뒤에만). 업데이트 채널은 없다: 개발판만 쓴다 (#301).
 */
public final class UpdateCommands {
    /** 업데이트 일꾼. 운영은 update.Updater (메인 스레드) */
    public interface Port {
        /** 지금 상태 여러 줄: 깔린 판, 새 버전·받기·설치 상태, 토큰 */
        String status();
        /** 최신 릴리스를 확인하고 끝난 뒤의 상태를 돌려준다 */
        String check() throws InterruptedException;
        /** 지금 단계: idle·checking·latest·available·downloading·ready·installing·failed */
        String phase();
        /** 받는 중이면 진행률 0~100 */
        int percent();
        /** 새 버전의 판 번호 (모르면 0) */
        int newVersion();
        /** 새 버전 받기를 시작한다 */
        void download();
        /** 받아 둔 APK 의 설치를 시작한다: 시스템 설치 확인 창이 필요하다 */
        void install();
        /** '눌러서 설치 확인' 알림을 띄운다 (Deck 이 앞에 없으면 확인 창이 저절로 뜨지 못한다) */
        void noticeInstall(int version);
        boolean hasToken();
        /** 토큰을 저장한다 (Keystore 로 암호화). 저장하지 못하면 IOException */
        void saveToken(char[] token) throws IOException, InterruptedException;
        void clearToken();
    }

    private UpdateCommands() { }

    public static void add(Commands cs, Port port, Jobs jobs) {
        cs.add(Command.of("update_status", "업데이트 상태")
                .desc("깔린 Pocketop 판, 새 버전이 있는지, 받기·설치 상태, 토큰이 있는지와 만료까지 남은 날.")
                .readOnly()
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("update_check", "업데이트 확인")
                .desc("최신 Pocketop 릴리스를 지금 확인한다 (평소에는 한 시간마다 저절로 확인한다).")
                .body(call -> Reply.ok(port.check())));
        cs.add(Command.of("update_download", "업데이트 받기")
                .desc("새 Pocketop 판의 APK 를 받아 둔다 (설치는 update_install). 새 버전이 있을 때만 (update_status).")
                .task()
                .body(call -> {
                    String ph = port.phase();
                    if (ph.equals("ready")) return Reply.ok("이미 받아 뒀어요 (판 " + port.newVersion() + "). 설치는 update_install");
                    if (!ph.equals("available")) return Reply.fail("받을 새 버전이 없어요. " + port.status());
                    port.download();
                    int last = -1;
                    for (int i = 0; i < 3600; i++) {
                        ph = port.phase();
                        if (!ph.equals("downloading")) break;
                        int pc = port.percent();
                        if (pc != last) { call.progress("받는 중 " + pc + "%"); last = pc; }
                        Thread.sleep(500);
                    }
                    return ph.equals("ready") ? Reply.ok("받았어요 (판 " + port.newVersion() + "). 설치는 update_install — Pocketop 이 다시 떠 세션이 끊겨요")
                            : Reply.fail("받지 못했어요. " + port.status());
                }));
        cs.add(Command.of("update_install", "업데이트 설치")
                .desc("받아 둔 새 Pocketop 판을 설치한다. 폰에 시스템 설치 확인 창이 뜨고(안 뜨면 Pocketop 알림 '눌러서 설치 확인' 을 누른다) 사용자가 '업데이트' 를 눌러야 한다. "
                        + "설치되면 Pocketop 이 다시 떠 터미널·데스크탑 세션이 끊긴다. 먼저 사용자에게 그 사실을 알린다.")
                .scheduled()
                .body(call -> {
                    if (!port.phase().equals("ready")) return Reply.fail("받아 둔 새 버전이 없어요 (먼저 update_download). " + port.status());
                    int version = port.newVersion();
                    return jobs.schedule("업데이트 설치", job -> {
                        // 설치되면 프로세스가 내려가 결과를 적을 수 없다: 다시 뜬 Deck 이 제 판을 보고 적는다
                        job.expectVersion(version, "폰에서 설치 확인을 기다려요 (판 " + version + ")");
                        port.install();
                        port.noticeInstall(version);
                        for (int i = 0; i < 1300; i++) {   // Updater 가 10분 뒤 세션을 버린다
                            Thread.sleep(500);
                            String ph = port.phase();
                            if (i > 4 && !ph.equals("installing")) return "설치하지 않았어요 (취소했거나 실패). " + port.status();
                        }
                        return "설치 확인이 오지 않았어요. " + port.status();
                    });
                }));
        cs.add(Command.of("update_token_set", "업데이트 토큰 넣기")
                .desc("GitHub 토큰(비공개 저장소의 Release 를 읽는 fine-grained 토큰)을 새로 넣는다. 토큰은 여기 인자로 주지 않는다: "
                        + "폰에 답장 칸이 있는 알림이 뜨고 사용자가 거기에 붙여 넣는다. 사용자에게 폰 알림을 보라고 알린다.")
                .body(call -> {
                    call.progress("폰 알림에서 토큰 입력을 기다려요");
                    char[] token = call.secret("업데이트 토큰 넣기", "GitHub 토큰 (github_pat_…)");
                    if (token == null) return Reply.fail("토큰을 받지 못했어요 (폰 알림에서 넣지 않았거나 " + Phone.WAIT_MINUTES + "분이 지났어요)");
                    try {
                        port.saveToken(token);
                    } finally {
                        java.util.Arrays.fill(token, '\0');
                    }
                    return Reply.ok("토큰을 저장했어요. " + port.check());
                }));
        cs.add(Command.of("update_token_clear", "업데이트 토큰 지우기")
                .desc("저장된 GitHub 토큰을 지운다. 비공개 저장소면 그 뒤로 업데이트 확인이 '토큰 필요' 로 실패한다.")
                .dangerous()
                .body(call -> {
                    if (!port.hasToken()) return Reply.ok("저장된 토큰이 없어요");
                    port.clearToken();
                    return Reply.ok("토큰을 지웠어요");
                }));
    }
}
