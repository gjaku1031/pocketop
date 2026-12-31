package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.backup.BackupRunner;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Arrays;

/**
 * Pocketop 백업 명령: 내보내기·가져오기 (위험: 폰 허용, 비밀번호는 폰 모달).
 * 둘 다 위험한 명령이고, 비밀번호는 폰 모달로만 받는다 (명령 인자·답·로그에 싣지 않는다). 형식과 암호화는 {@code guest.Backup} (ADR-0023).
 * 내보내기는 몇 분 걸리는 Task, 가져오기는 끝나면 Pocketop 을 다시 띄우므로 예약한 일이다.
 * 백업은 폰 허용 뒤 비밀번호를 기다리기 전부터 백업 진행 module 이 잡는다: 그동안 부른 다른 백업은 바로 거절, 비밀번호를 못 받으면 곧 푼다.
 * 데스크탑 내리기·머리줄 진행 글은 그 module 몫이다.
 */
public final class BackupCommands {
    /** 새 비밀번호의 최소 길이 (폰 화면의 내보내기 창과 같다) */
    static final int MIN_PASSWORD = 8;

    private BackupCommands() { }

    private static String lost(Call call, UbuntuFacts facts) {
        String picked = call.picked(), path = call.str("path");
        String name = picked != null ? facts.fileName(picked) : path.isEmpty() ? Texts.get(R.string.backup_newest) : path;
        return Texts.get(R.string.backup_import_warn, name, facts.lastBackup()) + (facts.monitorOpen() ? "\n" + Texts.get(R.string.ubuntu_closes) : "");
    }

    /**
     * 백업 명령 둘({@code backup_export}·{@code backup_import})을 코어에 넣는다.
     *
     * @param cs              넣을 명령 코어
     * @param backups         백업 진행 module (한 번에 하나만 돈다)
     * @param restartPocketop 가져온 설정·우분투로 Pocketop 을 다시 띄운다. 돌아왔으면 다시 띄우지 않은 것이다 (종료하면서 한 복원)
     * @param jobs            예약한 일 (가져오기는 Pocketop 을 다시 띄우므로 예약한다)
     * @param facts           허용 창에 보일 사실 (마지막 백업 때, 모니터가 열려 있는지)
     */
    public static void add(Commands cs, BackupRunner backups, Runnable restartPocketop, Jobs jobs, UbuntuFacts facts) {
        Command export = Command.of("backup_export", Texts.get(R.string.backup_export_title))
                .desc(Texts.get(R.string.backup_export_desc))
                .dangerous()
                .task()
                .body(call -> {
                    BackupRunner.Run run;
                    try { run = backups.tryStart(BackupRunner.Kind.EXPORT); }
                    catch (ShownFailure e) { return Reply.fail(FailureText.text(e)); }
                    try (BackupRunner.Run held = run) {
                        call.progress(Texts.get(R.string.backup_waiting));
                        char[] pw = call.secret(R.string.backup_password_new, R.string.backup_password_new_hint, MIN_PASSWORD);
                        if (pw == null) return Reply.fail(Texts.get(R.string.backup_password_none));
                        char[] again = null;
                        try {
                            if (pw.length < MIN_PASSWORD) return Reply.fail(Texts.get(R.string.backup_password_short, MIN_PASSWORD));
                            again = call.secret(R.string.backup_password_again, R.string.backup_password_again_hint);
                            if (again == null || !Arrays.equals(pw, again)) return Reply.fail(Texts.get(R.string.backup_password_differs));
                            String where = held.export(pw, call.picked(), call::progress);   // pw 는 export 가 지운다
                            return Reply.ok(Texts.get(call.picked() == null ? R.string.backup_saved : R.string.backup_saved_to, where));
                        } finally {
                            Arrays.fill(pw, '\0');
                            if (again != null) Arrays.fill(again, '\0');
                        }
                    }
                });
        // 무엇이 닫히는지 따로 말할 것이 있는 판만 (src/avf 의 strings_import.xml)
        if (!Texts.get(R.string.backup_export_warn).isEmpty()) export.warn(call -> Texts.get(R.string.backup_export_warn));
        cs.add(export);
        cs.add(Command.of("backup_import", Texts.get(R.string.backup_import_title))
                .desc(Texts.get(R.string.backup_import_desc))
                .optPath("path", Texts.get(R.string.backup_import_arg))
                .dangerous()
                .scheduled()
                .warn(call -> lost(call, facts))
                .body(call -> {
                    BackupRunner.Run run;
                    try { run = backups.tryStart(BackupRunner.Kind.IMPORT); }
                    catch (ShownFailure e) { return Reply.fail(FailureText.text(e)); }
                    // 손잡이는 예약이 됐을 때만 일 쪽으로 넘긴다: 찾기 실패·비밀번호 없음·예약 거절이면 여기서 푼다
                    boolean handed = false;
                    char[] pw = null;
                    try {
                        String name = call.picked() != null ? run.findPicked(call.picked()) : run.find(call.str("path"));
                        run.needRoom();
                        if (run.encrypted()) {
                            pw = call.secret(R.string.backup_password, R.string.backup_password_of, name);
                            if (pw == null) return Reply.fail(Texts.get(R.string.backup_import_no_password));
                        }
                        char[] password = pw;
                        boolean keepLocked = !call.byHand();   // 명령으로 시작한 복원은 무선 디버깅 쓰기·개발자 옵션을 바꾸지 않는다 (settings.CommandLocked)
                        Reply r = jobs.schedule(() -> Texts.get(R.string.backup_import_job), job -> {
                            java.util.function.Supplier<String> left;
                            try (BackupRunner.Run held = run) {
                                left = held.restore(password, job::note, keepLocked);   // password 는 restore 가 지운다
                            }
                            // 다시 뜬 Pocketop 이 머리줄에 한 번 알린다 (Jobs.load)
                            java.util.function.Supplier<String> more = () -> left == null ? "" : ". " + left.get();
                            job.done(() -> Texts.get(R.string.backup_imported, name) + more.get(), Texts.onPhone(() -> Texts.get(R.string.backup_imported_notice) + more.get()));
                            // 다시 띄우기 전에 풀면 곧 죽을 이 프로세스가 데스크탑을 하나 띄우고, 새로 뜬 Pocketop 이 또 띄운다 (F-62)
                            try { restartPocketop.run(); }
                            finally { run.showDesktop(); }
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
    
        // 시험 풀기: 마지막으로 내보낸 파일을 files/import 에 풀어 보기만 한다 (예전 디버그 인텐트 gui restoretest <비밀번호>).
        // 비밀번호는 인자가 아니라 폰의 입력 창으로 받는다 (ADR-0070: 비밀값은 명령이 받지 않는다)
        cs.add(Command.of("backup_check", Texts.get(R.string.backup_check_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.backup_check_desc))
                .task()
                .body(call -> {
                    BackupRunner.Run run;
                    try { run = backups.tryStart(BackupRunner.Kind.RESTORE_TEST); }
                    catch (ShownFailure e) { return Reply.fail(FailureText.text(e)); }
                    try (BackupRunner.Run held = run) {
                        String name = held.findLastExport();
                        held.needRoom();
                        char[] pw = null;
                        if (held.encrypted()) {
                            pw = call.secret(R.string.backup_password, R.string.backup_password_of, name);
                            if (pw == null) return Reply.fail(Texts.get(R.string.backup_import_no_password));
                        }
                        held.restore(pw, call::progress);   // pw 는 restore 가 지운다
                        return Reply.ok(Texts.get(R.string.backup_checked, name));
                    } catch (ShownFailure e) {
                        return Reply.fail(FailureText.text(e));
                    }
                }));
    }
}
