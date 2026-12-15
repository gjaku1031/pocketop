package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 백업 진행 module (#480): 프로세스에 하나 ({@code PocketopApp.backups}). 한 번에 백업 하나만 돈다 —
 * MCP 의 backup_export·backup_import, 디버그 {@code gui export}·{@code gui restoretest} 가 모두 {@link #tryStart} 로 잡고
 * 손잡이({@link Run})를 닫아 푼다. 검사와 잡기는 한 동작(compareAndSet)이라 둘이 같이 불러도 하나만 잡는다.
 * 손잡이가 데스크탑 내리기 → wake lock → 기다림 → 백업 파일 일 → 풀기와 머리줄 진행 글('백업: …')·결과 알림을 한 순서로 한다.
 * Pocketop 쪽 일은 {@link Port} 뒤에 있다 (운영은 {@code AndroidBackupPort}, 시험은 가짜).
 */
public final class BackupRunner {
    static final String TAG = Backup.TAG;

    /** 백업 일의 종류 */
    public enum Kind {
        /** 다운로드/Pocketop 으로 내보내기 (MCP backup_export, 디버그 gui export) */
        EXPORT(R.string.backup_export_title, R.string.notice_exporting, "export", R.string.backup_export_failed),
        /** 백업에서 가져오기 (MCP backup_import): 끝나면 Pocketop 을 다시 띄운다 */
        IMPORT(R.string.backup_import_title, R.string.notice_importing, "import", R.string.backup_import_failed),
        /** 시험 풀기 (디버그 gui restoretest): files/import 에 풀기만, 데스크탑을 내리지 않고 머리줄 없이 로그만 (#480 T15) */
        RESTORE_TEST(R.string.backup_import_title, null, "restoretest", R.string.backup_test_failed);

        /** Pocketop 이 데스크탑을 내린 까닭 (모니터 안내 제목의 글 번호, {@code MonitorNotice}). 내리지 않으면 null */
        public final Integer hold;
        /** 로그 줄의 앞말 ('export <글>' · 'export 실패: …', tools/debug/gui-wait.sh 의 끝 패턴) */
        final String log;
        /** 실패 한 줄의 앞 글 번호 (FailureText) */
        final int failed;

        /** 지금 하는 일의 이름 (글 번호) */
        final int title;

        Kind(int title, Integer hold, String log, int failed) { this.title = title; this.hold = hold; this.log = log; this.failed = failed; }
    }

    /** 가져올 백업 파일 하나 (찾은 것) */
    public interface Source {
        /** 보일 이름 */
        String name();
        boolean encrypted() throws IOException;
        /** swap false: 시험 풀기 (filesDir/import 에 풀기만). password 는 다 쓰면 지운다. 돌려주는 값: 사용자가 볼 남은 일, 없으면 null */
        String restore(char[] password, Consumer<String> progress, boolean swap) throws IOException;
    }

    /** Pocketop 쪽 일 (운영은 {@code AndroidBackupPort}, 시험은 가짜). 아무 스레드에서나 부른다 */
    public interface Port {
        /** 데스크탑을 내릴 화면(Activity)이 붙어 있나 */
        boolean screen();
        /** 확장을 깔고 있다: 깔다 만 우분투를 담거나, 까는 도중에 홈을 갈아 끼우지 않는다 */
        boolean extensionBusy();
        /** 화면으로 데스크탑을 내린다 (모니터는 그 까닭의 안내). 화면이 없으면 false */
        boolean holdDesktop(int why);
        /** 그 까닭으로 내린 데스크탑을 다시 띄운다 (화면이 없어도) */
        void releaseDesktop(int why);
        /** CPU 가 잠들지 않게 잡는다. 돌려준 것을 부르면 놓는다 */
        Runnable awake(String what);
        /** 확장의 저절로 도는 프로그램을 모두 내린다. 다 내려가면 돌아온다. 돌려준 것을 부르면 다시 띄운다 */
        Runnable holdPrograms();
        /** 데스크탑 프로그램이 내려갈 시간을 기다린다 (취소면 InterruptedException) */
        void settle() throws InterruptedException;
        /** picked(사람이 고른 파일의 주소)에, null 이면 다운로드/Pocketop 에 암호화한 백업을 쓴다. 돌려주는 값: 저장한 자리. password 는 다 쓰면 지운다 */
        String export(char[] password, String picked, Consumer<String> progress) throws IOException;
        /** 게스트 경로의 백업 파일, 비었으면 다운로드/Pocketop 의 가장 최근 백업. 없으면 ShownFailure */
        Source find(String guestPath) throws IOException;
        /** 사람이 시스템 파일 창에서 고른 파일 */
        Source picked(String uri);
        /** 방금 내보낸 파일, 없으면 다운로드/Pocketop 의 최근 백업. 없으면 null */
        Source lastExport();
        /** 머리줄 진행 글 (끝낼 때까지 회색) */
        void progress(String text);
        void progressEnd();
        /** 머리줄 잠깐 알림: 결과(회색)·실패(주황) */
        void info(String text);
        void warn(String text);
        /** 앱 로그 한 줄 */
        void log(@NotShown("앱 로그") String line);
    }

    private final Port port;
    /** 지금 도는 백업 (없으면 null). 검사와 잡기는 compareAndSet 한 번 */
    private final AtomicReference<Run> current = new AtomicReference<>();
    private final GuestWork work;

    public BackupRunner(Port port, GuestWork work) { this.port = port; this.work = work; }

    /**
     * 백업 하나를 잡는다 (#480 U2: 비밀번호를 기다리기 전부터 '백업 중'). 다른 백업이 돌고 있으면 backup_busy, 우분투를 까는 중이면 ubuntu_work_busy.
     * 내보내기·가져오기는 데스크탑을 내려야 해서 화면이 없으면 backup_needs_screen (데스크탑을 내리는 길이 화면에 있다)
     */
    public Run tryStart(Kind kind) throws ShownFailure {
        if (kind.hold != null && !port.screen()) throw new ShownFailure(Texts.get(R.string.backup_needs_screen));
        Run r = new Run(kind);
        if (!current.compareAndSet(null, r)) throw new ShownFailure(Texts.get(R.string.backup_busy));
        if (!work.take(kind.title)) {
            current.set(null);
            throw new ShownFailure(Texts.get(R.string.ubuntu_work_busy, work.now()));
        }
        if (port.extensionBusy()) {   // 잡은 뒤에 본다 (GuestInstall.start 와 같은 까닭)
            work.free();
            current.set(null);
            throw new ShownFailure(Texts.get(R.string.backup_extension_busy));
        }
        failed = null;
        return r;
    }

    /** 마지막 백업·복원이 안 된 까닭 (설치 가이드). 됐거나 한 적이 없으면 null */
    public String failed() { return failed; }

    /** 앞 프로세스가 백업하다 죽었다: 비밀번호를 남겨 두지 않아 이어서 할 수 없다. 다시 하라고 알린다 */
    public void interrupted() {
        failed = Texts.get(R.string.backup_interrupted);
        work.fail(Texts.get(R.string.pocketop_quit_backup), failed);
    }

    private volatile String failed;

    /** 지금 도는 백업의 이름과 진행 한 줄 (설정 화면). 없으면 null */
    public String now() {
        Run r = current.get();
        return r == null ? null : Texts.get(r.kind.title) + (r.last.isEmpty() ? "" : " · " + r.last);
    }

    /** 백업 하나가 잡혀 있다 (비밀번호를 기다리는 때부터 손잡이를 닫을 때까지). 종료 타일이 그동안 Pocketop 을 끄지 않는다 (#496) */
    public boolean busy() { return current.get() != null; }

    /** 잡은 백업의 손잡이. {@link #close} 로 푼다 (닫은 뒤 온 진행 줄은 버린다) */
    @NotShown("디버그 gui restoretest 의 답")
    public final class Run implements AutoCloseable {
        final Kind kind;
        /** 부른 쪽의 진행 줄 (MCP Task 의 statusMessage) */
        private volatile Consumer<String> caller = t -> { };
        private volatile String last = "";
        /** 일이 끝났거나 손잡이를 닫았다: 늦게 온 진행 줄(Backup 의 진행 타이머)이 머리줄에 다시 뜨지 않게. this 잠금 */
        private boolean ended;
        /** 가져오기·시험 풀기가 찾은 파일 */
        private volatile Source found;
        /** 내린 확장의 프로그램을 다시 띄운다. 데스크탑과 함께 푼다: 가져온 뒤 곧 죽을 이 프로세스가 띄우면 새로 뜬 앱이 또 띄운다 (F-62) */
        private volatile Runnable programsBack = () -> { };

        Run(Kind kind) { this.kind = kind; }

        /**
         * 데스크탑을 내리고 그 비밀번호로 picked(null 이면 다운로드/Pocketop)에 암호화한 백업을 쓴다. 돌려주는 값: 저장한 자리.
         * 끝나면(실패해도) 데스크탑을 다시 띄우고 머리줄에 결과를 잠깐 알린다. password 는 다 쓰면 지운다
         */
        public String export(char[] password, String picked, Consumer<String> progress) throws IOException, InterruptedException {
            need(Kind.EXPORT);
            String where = run(password, progress, () -> port.export(password, picked, this::line));
            port.info(Texts.get(R.string.backup_stored, where));
            return where;
        }

        /**
         * 가져올 파일을 찾아 이 손잡이에 쥔다 (#480 T4: 가져오기 한 번에 하나): 게스트 경로, 비었으면 다운로드/Pocketop 의 가장 최근 백업.
         * 돌려주는 값: 보일 이름. 없으면 ShownFailure
         */
        public String find(String guestPath) throws IOException {
            need(Kind.IMPORT);
            found = port.find(guestPath);
            return found.name();
        }

        /** 사람이 고른 파일을 쥔다. 돌려주는 값: 보일 이름 */
        public String findPicked(String uri) {
            need(Kind.IMPORT);
            found = port.picked(uri);
            return found.name();
        }

        /** 시험 풀기의 파일을 찾아 쥔다: 방금 내보낸 것, 없으면 다운로드/Pocketop 의 최근 백업. 돌려주는 값: 보일 이름 */
        public String findLastExport() throws ShownFailure {
            need(Kind.RESTORE_TEST);
            found = port.lastExport();
            if (found == null) throw new ShownFailure("내보낸 파일 없음 (먼저 gui export)");
            return found.name();
        }

        /** 찾은 파일이 암호화된 백업인지 */
        public boolean encrypted() throws IOException { return found().encrypted(); }

        /**
         * 찾은 파일에서 가져온다: 가져오기는 데스크탑을 내린 채 바꾸고, 시험 풀기는 files/import 에 풀기만.
         * 가져오기가 됐으면 데스크탑은 내린 채다: 앱을 다시 띄우거나 {@link #showDesktop} 을 부른다 (F-62). 안 됐으면 여기서 다시 띄운다.
         * password 는 다 쓰면 지운다 (예전 tar.gz 면 null). 돌려주는 값: 사용자가 볼 남은 일 (옮기지 못한 것), 없으면 null
         */
        public String restore(char[] password, Consumer<String> progress) throws IOException, InterruptedException {
            Source s = found();
            return run(password, progress, () -> s.restore(password, this::line, kind == Kind.IMPORT));
        }

        private Source found() {
            if (found == null) throw new IllegalStateException("찾은 파일이 없음 (find 를 먼저)");
            return found;
        }

        private void need(Kind k) { if (kind != k) throw new IllegalStateException(kind + " 손잡이로 " + k + " 을 부름"); }

        /**
         * 일 하나를 이 종류의 순서로 (#480 T2): 데스크탑 내리기 → 머리줄 진행 글 → wake lock → 확장의 프로그램 내리기 → 데스크탑 프로그램이 내려갈 기다림 →
         * 일(취소가 닿지 않는 스레드, T18) → wake lock 풀기 → 진행 글 끝 → 확장의 프로그램과 데스크탑 풀기 (가져오기는 안 됐을 때만). 실패는 로그와 머리줄 주황 알림 뒤 그대로 던진다.
         * 시험 풀기는 데스크탑을 내리지 않고 로그만 (T15)
         */
        private <T> T run(char[] password, Consumer<String> progress, Work<T> work) throws IOException, InterruptedException {
            caller = progress;
            try {
                if (kind.hold == null) return work.run();
                if (!port.holdDesktop(kind.hold)) throw new ShownFailure(Texts.get(R.string.backup_needs_screen));
                boolean restarting = false;
                try {
                    line(Texts.get(R.string.backup_preparing));
                    Runnable asleep = port.awake(kind.log);
                    try {
                        programsBack = port.holdPrograms();
                        port.settle();   // 여기까지는 취소를 받는다 (InterruptedException)
                        T result = toEnd(work);
                        restarting = kind == Kind.IMPORT;
                        return result;
                    } finally {
                        asleep.run();
                    }
                } finally {
                    end();
                    port.progressEnd();
                    if (!restarting) showDesktop();
                }
            } catch (IOException | InterruptedException | RuntimeException | Error e) {
                String text = FailureText.of(TAG, Texts.get(kind.failed), e);
                port.log(kind.log + " 실패: " + text);
                if (kind.hold != null) {
                    failed = text;
                    BackupRunner.this.work.fail(Texts.get(kind.title), FailureText.text(e));
                    port.warn(Texts.get(R.string.backup_line, text));
                }
                throw e;
            } finally {
                if (password != null) java.util.Arrays.fill(password, '\0');
            }
        }

        /**
         * 내린 데스크탑과 확장의 프로그램을 다시 띄운다. 여기서 난 실패(메인 스레드 시간 넘김 등)는 로그에만: 던지면 finally 에서 원래 결과(저장·실패)를 가린다
         */
        public void showDesktop() {
            programsBack.run();
            programsBack = () -> { };
            try {
                port.releaseDesktop(kind.hold);
            } catch (RuntimeException e) {
                port.log(kind.log + " 데스크탑 다시 띄우기 실패: " + FailureText.of(TAG, "데스크탑을 다시 띄우지 못했어요", e));
            }
        }

        /**
         * 취소(interrupt)가 닿지 않는 스레드에서 끝까지 돌리고 기다린다 (#480 T18: 데스크탑을 내린 뒤엔 그만두지 않는다 —
         * 부른 스레드의 interrupt 가 게스트 tar 기다리기에 닿으면 반쯤 하다 만다). 기다리는 동안 온 interrupt 는 받지 않고 지운다
         */
        private <T> T toEnd(Work<T> work) throws IOException {
            java.util.concurrent.FutureTask<T> f = new java.util.concurrent.FutureTask<>(work::run);
            new Thread(f, "pocketop-" + kind.log).start();
            for (;;) {
                try {
                    return f.get();
                } catch (InterruptedException e) {
                    // 받지 않는다 (InterruptedException 이 표시를 지웠다): 끝까지 기다린다
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable c = e.getCause();
                    if (c instanceof IOException) throw (IOException) c;
                    if (c instanceof RuntimeException) throw (RuntimeException) c;
                    if (c instanceof Error) throw (Error) c;
                    throw new IllegalStateException(c);
                }
            }
        }

        /** 진행 한 줄: 머리줄('백업: …')·로그('<종류> …')·부른 쪽. 시험 풀기는 로그만. 끝난 뒤 온 줄은 버린다 (T17) */
        private synchronized void line(String text) {
            if (ended) return;
            last = text;
            if (kind.hold != null) port.progress(Texts.get(R.string.backup_line, text));
            port.log(kind.log + " " + text);
            caller.accept(text);
        }

        private synchronized void end() { ended = true; }

        @Override public void close() {
            end();
            if (current.get() != this) return;   // 두 번 닫아도 다음 일의 자리를 풀지 않게
            current.set(null);
            work.free();
        }
    }

    /** 백업 일 하나 (취소가 닿지 않는 스레드에서 돈다) */
    private interface Work<T> { T run() throws IOException; }
}
