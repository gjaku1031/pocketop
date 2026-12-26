package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** 백업 진행 module 의 가짜 Pocketop 쪽 (#480): 한 일을 차례로 적는다. 백업 명령 시험도 쓴다 */
public final class FakeBackupPort implements BackupRunner.Port {
    /** 한 일 차례 (여러 스레드에서 적는다) */
    public final List<String> did = Collections.synchronizedList(new ArrayList<>());
    public volatile boolean screen = true;
    public volatile boolean settleInterrupted;
    /** export 가 할 일 (없으면 진행 한 줄 뒤 "다운로드/Pocketop/b.pocketopbak" 를 돌려준다) */
    public volatile ExportWork exportWork;
    public volatile BackupRunner.Source last;
    /** 데스크탑 풀기가 던진다 (메인 스레드 30초 시간 넘김 같은 것) */
    public volatile boolean releaseFails;
    /** 풀 자리가 모자란다 */
    public volatile boolean noRoom;
    /** 시험 풀기 파일 찾기가 던진다 (MediaStore 의 SecurityException 같은 것) */
    public volatile RuntimeException lastExportFails;

    public interface ExportWork { String run(Consumer<String> progress) throws IOException; }

    @Override public boolean screen() { return screen; }
    @Override public boolean holdDesktop(int why) { if (!screen) return false; did.add("hold " + Texts.get(why)); return true; }
    @Override public void releaseDesktop(int why) {
        did.add("release " + Texts.get(why));
        if (releaseFails) throw new IllegalStateException("메인 스레드의 일이 실패");
    }
    @Override public Runnable awake(String what) { did.add("awake " + what); return () -> did.add("asleep " + what); }
    @Override public void settle() throws InterruptedException {
        did.add("settle");
        if (settleInterrupted) throw new InterruptedException();
    }
    @Override public String export(char[] password, String picked, Consumer<String> progress) throws IOException {
        did.add("export " + new String(password) + (picked == null ? "" : " → " + picked));
        if (exportWork != null) return exportWork.run(progress);
        progress.accept("담는 중");
        return "다운로드/Pocketop/b.pocketopbak";
    }
    /** "/없는" 은 없는 파일 */
    @Override public BackupRunner.Source find(String guestPath) throws IOException {
        if (guestPath.equals("/없는")) throw new ShownFailure("파일 없음: " + guestPath);
        return source(guestPath.isEmpty() ? "가장 최근 백업" : guestPath);
    }
    @Override public BackupRunner.Source picked(String uri) { return source(uri); }
    @Override public BackupRunner.Source lastExport() {
        if (lastExportFails != null) throw lastExportFails;
        return last;
    }
    @Override public void progress(String text) { did.add("진행 " + text); }
    @Override public void progressEnd() { did.add("진행 끝"); }
    @Override public void info(String text) { did.add("안내 " + text); }
    @Override public void warn(String text) { did.add("경고 " + text); }
    @Override public void log(String line) { did.add("로그 " + line); }

    /** 가져온 뒤 사람이 볼 남은 일 (null 이면 없음) */
    public volatile java.util.function.Supplier<String> left;

    /** 암호화된 백업 파일 하나. 이름이 "/깨진" 이면 틀린 비밀번호로 실패한다 */
    public BackupRunner.Source source(String name) {
        return new BackupRunner.Source() {
            @Override public String name() { return name; }
            @Override public boolean encrypted() { return true; }
            @Override public void needRoom() throws IOException { if (noRoom) throw new ShownFailure("폰 저장 공간 부족"); }
            @Override public java.util.function.Supplier<String> restore(char[] password, Consumer<String> progress, boolean swap, boolean keepLocked) throws IOException {
                did.add("restore " + name + " " + new String(password) + (swap ? "" : " (시험)") + (keepLocked ? " (잠긴 열쇠 둠)" : ""));
                if (name.equals("/깨진")) throw new ShownFailure("비밀번호가 틀렸어요");
                progress.accept("푸는 중");
                return left;
            }
        };
    }
}
