package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.BackupRunner;

import java.util.Arrays;

/**
 * Deck 백업 명령 (#301 기능 표 "Deck 백업 내보내기·가져오기 → MCP (위험: 폰 허용, 비밀번호는 알림 답장)").
 * 둘 다 위험한 명령이고, 비밀번호는 폰 알림의 답장 칸으로만 받는다 (MCP 인자·답·로그에 싣지 않는다). 형식과 암호화는 {@code guest.Backup} (ADR-0023).
 * 내보내기는 몇 분 걸리는 Task, 가져오기는 끝나면 Deck 을 다시 띄우므로 예약한 일이다.
 * 백업은 폰 허용 뒤 비밀번호를 기다리기 전부터 백업 진행 module 이 잡는다 (#480 U2·U4): 그동안 부른 다른 백업은 바로 거절, 비밀번호를 못 받으면 곧 푼다.
 * 데스크탑 내리기·머리줄 진행 글은 그 module 몫이다.
 */
public final class BackupCommands {
    /** 새 비밀번호의 최소 길이 (폰 덱의 내보내기 창과 같다) */
    static final int MIN_PASSWORD = 8;

    private BackupCommands() { }

    /** @param restartDeck 가져온 설정·우분투로 Deck 을 다시 띄운다 (돌아오지 않는다) */
    public static void add(Commands cs, BackupRunner backups, Runnable restartDeck, Jobs jobs) {
        cs.add(Command.of("backup_export", "Pocketop 백업 내보내기")
                .desc("설정·앱 파일(문라이트 페어링 키 등)·우분투 전체를 비밀번호로 암호화한 파일 하나로 폰의 다운로드/Pocketop 폴더에 내보낸다 (게스트에서는 /sdcard/Download/Pocketop/). "
                        + "몇 분 걸리고 우분투 데스크탑은 꺼진다. 비밀번호는 여기 인자로 받지 않는다: 폰 알림의 답장 칸에 사용자가 두 번 넣는다.")
                .dangerous()
                .task()
                .body(call -> {
                    BackupRunner.Run run;
                    try { run = backups.tryStart(BackupRunner.Kind.EXPORT); }
                    catch (ShownFailure e) { return Reply.fail(FailureText.text(e)); }
                    try (BackupRunner.Run held = run) {
                        call.progress("폰 알림에서 백업 비밀번호를 기다려요");
                        char[] pw = call.secret("백업 비밀번호 정하기", "새 비밀번호 (" + MIN_PASSWORD + "자 이상, 잊으면 못 풀어요)");
                        if (pw == null) return Reply.fail("비밀번호를 받지 못해 내보내지 않았어요");
                        char[] again = null;
                        try {
                            if (pw.length < MIN_PASSWORD) return Reply.fail("비밀번호는 " + MIN_PASSWORD + "자 이상이어야 해요. 다시 불러 주세요");
                            again = call.secret("백업 비밀번호 한 번 더", "같은 비밀번호를 한 번 더");
                            if (again == null || !Arrays.equals(pw, again)) return Reply.fail("두 번 넣은 비밀번호가 달라 내보내지 않았어요. 다시 불러 주세요");
                            String where = held.export(pw, call::progress);   // pw 는 export 가 지운다
                            return Reply.ok("백업을 저장했어요: " + where + " (게스트에서는 /sdcard/Download/Pocketop/). 비밀번호를 잊으면 풀 수 없어요");
                        } finally {
                            Arrays.fill(pw, '\0');
                            if (again != null) Arrays.fill(again, '\0');
                        }
                    }
                }));
        cs.add(Command.of("backup_import", "Pocketop 백업 가져오기")
                .desc("Pocketop 백업 파일(.deckbak)에서 설정·앱 파일·우분투를 가져온다: 지금 우분투와 설정이 백업의 것으로 바뀌고 Pocketop 이 다시 뜬다. "
                        + "끝까지 풀어 확인한 뒤에야 바꾸므로 실패하면 지금 것이 그대로 남는다. 비밀번호는 폰 알림의 답장 칸으로 받는다.")
                .optStr("path", "백업 파일의 게스트 경로 (비우면 다운로드/Pocketop 의 가장 최근 백업)")
                .dangerous()
                .scheduled()
                .body(call -> {
                    BackupRunner.Run run;
                    try { run = backups.tryStart(BackupRunner.Kind.IMPORT); }
                    catch (ShownFailure e) { return Reply.fail(FailureText.text(e)); }
                    // 손잡이는 예약이 됐을 때만 일 쪽으로 넘긴다 (#480 T14): 찾기 실패·비밀번호 없음·예약 거절이면 여기서 푼다
                    boolean handed = false;
                    char[] pw = null;
                    try {
                        String name = run.find(call.str("path"));
                        if (run.encrypted()) {
                            pw = call.secret("백업 비밀번호", name + " 의 비밀번호");
                            if (pw == null) return Reply.fail("비밀번호를 받지 못해 가져오지 않았어요");
                        }
                        char[] password = pw;
                        Reply r = jobs.schedule("백업 가져오기", job -> {
                            try (BackupRunner.Run held = run) {
                                held.restore(password, job::note);   // password 는 restore 가 지운다
                            }
                            // 다시 뜬 Deck 이 머리줄에 한 번 알린다 (#480 U3, Jobs.load)
                            job.done(name + " 에서 가져왔어요. Pocketop 을 다시 띄웠어요", "백업을 가져왔어요");
                            restartDeck.run();
                            return null;
                        });
                        handed = !r.error;
                        return r;
                    } finally {
                        if (!handed) {
                            run.close();
                            if (pw != null) Arrays.fill(pw, '\0');
                        }
                    }
                }));
    }
}
