package io.github.gjaku1031.pocketop.command;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 예약한 일·게스트 경로·파일과 백업 명령 (#302) */
class JobsAndFilesTest {
    @TempDir File dir;
    final List<Runnable> later = new ArrayList<>();
    /** 예약한 일이 안 됐다고 사람에게 알린 글 */
    final List<String> told = new ArrayList<>();
    final Fakes.FakePhone phone = new Fakes.FakePhone();

    Jobs jobs() { return new Jobs(dir, later::add, told::add); }

    Reply run(Commands cs, String line) {
        Commands.Parsed p = cs.parse(line);
        assertNull(p.error, p.error);
        return cs.run(new Call(p.command, p.args, Commands.phoneIo(phone, t -> { })));
    }

    // ---- 예약한 일 ----
    private static boolean hangul(String t) { return t != null && t.matches("(?s).*[가-힣].*"); }

    /** 같은 일이라도 터미널(pocketop status)에는 영어, 폰(종료 타일·실패 알림)에는 폰의 언어 (결정 128) */
    @Test void 남긴_끝은_읽는_쪽의_언어로() {
        Jobs j = jobs();
        j.schedule(() -> Texts.get(R.string.file_settings_import_title), job -> { job.done(() -> Texts.get(R.string.job_soon)); return null; });
        assertTrue(hangul(j.running()), "종료 타일은 폰의 언어: " + j.running());
        assertTrue(hangul(Texts.inTerminal(j::running)), "터미널에서 읽어도 종료 타일 글은 폰의 언어로 꺼낸다");
        later.get(0).run();
        assertTrue(hangul(CommandStatus.lastJob()), CommandStatus.lastJob());
        assertFalse(hangul(Texts.inTerminal(CommandStatus::lastJob)), Texts.inTerminal(CommandStatus::lastJob));
        CommandStatus.setLastJob(null);
        jobs().load(1);   // 다시 뜬 Pocketop 도 파일에서 두 언어를 읽는다
        assertTrue(hangul(CommandStatus.lastJob()), CommandStatus.lastJob());
        assertFalse(hangul(Texts.inTerminal(CommandStatus::lastJob)), Texts.inTerminal(CommandStatus::lastJob));
    }

    @Test void 실패는_알림은_폰의_언어_남긴_끝은_읽는_쪽의_언어() {
        Jobs j = jobs();
        j.schedule(() -> Texts.get(R.string.backup_import_job), job -> { throw new Jobs.Failed(() -> Texts.get(R.string.job_soon)); });
        later.get(0).run();
        assertTrue(hangul(told.get(0)), told.toString());
        assertTrue(hangul(CommandStatus.lastJob()), CommandStatus.lastJob());
        assertFalse(hangul(Texts.inTerminal(CommandStatus::lastJob)), Texts.inTerminal(CommandStatus::lastJob));
    }

    @Test void 다른_스레드로_넘긴_일에_글의_언어가_따라간다() throws Exception {
        java.util.concurrent.Callable<String> c = Texts.inTerminal(() -> Texts.carry(() -> Texts.get(R.string.job_soon)));
        java.util.concurrent.FutureTask<String> f = new java.util.concurrent.FutureTask<>(c);
        new Thread(f).start();
        assertFalse(hangul(f.get()), "터미널에서 넘긴 일은 메인 스레드에서도 영어: " + f.get());
        assertTrue(hangul(Texts.carry(() -> Texts.get(R.string.job_soon)).call()), "폰 쪽에서 넘긴 일은 폰의 언어");
    }

    @Test void 예약하면_바로_답하고_일은_나중에_돈다() {
        Jobs j = jobs();
        List<String> did = new ArrayList<>();
        Reply r = j.schedule("설정 가져오기", job -> { did.add("일"); return "바꿨어요"; });
        assertFalse(r.error);
        assertTrue(r.text.contains("예약됨"));
        assertTrue(did.isEmpty(), "답이 먼저 나간다");
        assertEquals("설정 가져오기 — 예약됨: 곧 시작", CommandStatus.lastJob());
        later.get(0).run();
        assertEquals("설정 가져오기 — 끝: 바꿨어요", CommandStatus.lastJob());
    }

    @Test void 도는_일이_있으면_또_예약하지_않는다() {
        Jobs j = jobs();
        j.schedule("가", job -> "끝");
        assertTrue(j.schedule("나", job -> "끝").error);
        later.get(0).run();
        assertFalse(j.schedule("나", job -> "끝").error);
    }

    @Test void 예약했거나_도는_일의_제목을_끝날_때까지_알린다() {
        // 종료 타일 (#496): 그동안 Pocketop 을 끄지 않는다
        Jobs j = jobs();
        assertNull(j.running());
        j.schedule("백업 가져오기", job -> "끝");
        assertEquals("백업 가져오기", j.running(), "예약만 해도 (곧 돈다)");
        later.get(0).run();
        assertNull(j.running());
    }

    @Test void 실패는_사용자_글로_남는다() {
        Jobs j = jobs();
        j.schedule("백업 가져오기", job -> { throw new io.github.gjaku1031.pocketop.failure.ShownFailure("비밀번호가 틀렸어요"); });
        later.get(0).run();
        assertTrue(CommandStatus.lastJob().startsWith("백업 가져오기 — 실패: ") && CommandStatus.lastJob().contains("비밀번호가 틀렸어요"), CommandStatus.lastJob());
    }

    @Test void 끝을_미리_적고_Pocketop_이_다시_떠도_읽힌다() {
        jobs().schedule("설정 가져오기", job -> { job.done("바꿨어요. Pocketop 다시 시작됨"); return null; });
        later.get(0).run();
        CommandStatus.setLastJob(null);
        jobs().load(100);
        assertEquals("설정 가져오기 — 끝: 바꿨어요. Pocketop 다시 시작됨", CommandStatus.lastJob());
    }

    @Test void 다시_뜬_Pocketop_에_알릴_끝은_한_번만_돌려준다() {
        jobs().schedule("백업 가져오기", job -> { job.done("b.pocketopbak에서 가져옴. Pocketop 다시 시작됨", "백업 가져옴"); return null; });
        later.get(0).run();
        assertEquals("백업 가져옴", jobs().load(100));
        assertEquals("백업 가져오기 — 끝: b.pocketopbak에서 가져옴. Pocketop 다시 시작됨", CommandStatus.lastJob());
        assertNull(jobs().load(100), "그다음에 뜬 Pocketop 은 또 알리지 않는다");
        assertEquals("백업 가져오기 — 끝: b.pocketopbak에서 가져옴. Pocketop 다시 시작됨", CommandStatus.lastJob());
    }

    @Test void 알릴_끝이_없는_일은_다시_떠도_알리지_않는다() {
        jobs().schedule("설정 가져오기", job -> { job.done("바꿨어요"); return null; });
        later.get(0).run();
        assertNull(jobs().load(100));
    }

    @Test void 업데이트_설치는_다시_뜬_판으로_성공을_가린다() {
        jobs().schedule("업데이트 설치", job -> { job.expectVersion(482300, "설치 확인을 기다려요"); return null; });
        later.get(0).run();
        jobs().load(482300);
        assertEquals("업데이트 설치 — 끝: 설치됨 (버전 482300)", CommandStatus.lastJob());
    }

    @Test void 판이_그대로면_설치되지_않은_것() {
        jobs().schedule("업데이트 설치", job -> { job.expectVersion(482300, "설치 확인을 기다려요"); return null; });
        later.get(0).run();
        jobs().load(482234);
        assertTrue(CommandStatus.lastJob().startsWith("업데이트 설치 — 실패: 설치 안 됨"), CommandStatus.lastJob());
    }

    /** 부른 화면은 '예약했어요' 만 받았다 (#128) */
    @Test void 예약한_일이_안_되면_까닭을_알린다() {
        Jobs j = jobs();
        j.schedule("우분투 다시 설치", job -> { throw new io.github.gjaku1031.pocketop.failure.ShownFailure("자리가 모자라요"); });
        later.get(0).run();
        assertEquals(List.of("우분투 다시 설치 실패: 자리가 모자라요"), told);
        assertNull(j.running());
        j.schedule("설정 가져오기", job -> "바꿨어요");
        later.get(1).run();
        assertEquals(1, told.size(), "된 일은 알리지 않는다");
    }

    @Test void 하는_중에_Pocketop_이_내려갔으면_끝을_모른다고_적는다() {
        jobs().schedule("우분투 교체", job -> { job.note("받는 중 40%"); throw new Error("프로세스가 죽음"); });
        assertThrows(Error.class, () -> later.get(0).run());
        jobs().load(1);
        assertTrue(CommandStatus.lastJob().contains("끝나기 전에 Pocketop이 다시 시작됨") && CommandStatus.lastJob().contains("받는 중 40%"), CommandStatus.lastJob());
    }

    // ---- 게스트 경로 ----
    @Test void 게스트_경로를_폰_경로로() {
        File root = new File("/data/files/linuxfs"), shared = new File("/storage/emulated/0");
        assertEquals("/data/files/linuxfs/home/ubuntu/a.json", GuestPath.host(root, "/home/ubuntu", shared, "~/a.json").getPath());
        assertEquals("/data/files/linuxfs/home/ubuntu/d/a.json", GuestPath.host(root, "/home/ubuntu", shared, "d/a.json").getPath());
        assertEquals("/data/files/linuxfs/tmp/x", GuestPath.host(root, "/home/ubuntu", shared, "/tmp/x").getPath());
        assertEquals("/storage/emulated/0/Download/Pocketop/b.pocketopbak", GuestPath.host(root, "/home/ubuntu", shared, "/sdcard/Download/Pocketop/b.pocketopbak").getPath());
        assertEquals("/data/files/linuxfs/etc/passwd", GuestPath.host(root, "/home/ubuntu", shared, "/tmp/../../../etc/passwd").getPath(), ".. 로 rootfs 밖으로 나가지 못한다");
        assertThrows(Call.BadArgs.class, () -> GuestPath.host(root, "/home/ubuntu", shared, " "));
        assertEquals("/home/ubuntu/a/b", GuestPath.guest("/home/ubuntu", "~/a/./c/../b/"));
        assertEquals("/sdcard/x", GuestPath.guest("/home/ubuntu", "/sdcard/x"), "게스트가 아는 이름 그대로");
        assertEquals("/home/ubuntu/--x", GuestPath.guest("/home/ubuntu", "--x"), "옵션이 되지 않는다");
        assertThrows(Call.BadArgs.class, () -> GuestPath.guest("/home/ubuntu", " "));
    }

    // ---- 파일 명령 ----
    final Map<String, byte[]> files = new HashMap<>();
    final List<String> did = new ArrayList<>();
    final FileCommands.Port filePort = new FileCommands.Port() {
        @Override public byte[] read(String p, int max) throws IOException {
            if (!files.containsKey(p)) throw new io.github.gjaku1031.pocketop.failure.ShownFailure("파일 없음: " + p);
            return files.get(p);
        }
        @Override public void write(String p, byte[] data) { files.put(p, data); }
        @Override public String exportSettings() { return "{\"format\":\"pocketop-settings\"}"; }
        @Override public java.util.function.Supplier<String> importSettings(String text, boolean keepLocked) { did.add("import " + text + (keepLocked ? " (잠긴 열쇠 둠)" : "")); return () -> Texts.get(R.string.set_kept_off, "autoStart"); }
        @Override public void restartPocketop() { did.add("restart"); }
    };

    @Test void 설정을_게스트_경로로_내보내고_가져오기는_예약한다() {
        Commands cs = new Commands();
        FileCommands.add(cs, filePort, jobs());
        assertFalse(run(cs, "settings export ~/s.json").error);
        assertEquals("{\"format\":\"pocketop-settings\"}", new String(files.get("~/s.json"), StandardCharsets.UTF_8));
        Reply r = run(cs, "settings import ~/s.json");
        assertTrue(r.text.contains("예약됨"), r.text);
        assertTrue(did.isEmpty(), "답이 나간 뒤에 바꾼다");
        later.get(0).run();
        assertEquals(List.of("import {\"format\":\"pocketop-settings\"} (잠긴 열쇠 둠)", "restart"), did, "화면 밖에서 가져오면 명령으로 바뀌지 않는 열쇠는 지금 값을 둔다");
        assertTrue(CommandStatus.lastJob().contains("Pocketop 다시 시작됨"));
        noKoreanInTerminal("autoStart");
    }

    /** 한 언어로 굳힌 결과가 영어 자리에도 들어가면 다음 {@code pocketop status} 에 한국어가 섞인다 */
    private static void noKoreanInTerminal(String has) {
        String terminal = Texts.inTerminal(CommandStatus::lastJob);
        assertTrue(terminal.contains(has), terminal);
        assertFalse(terminal.matches("(?s).*[가-힣].*"), terminal);
    }

    @Test void 되돌린_뒤_남은_일은_폰과_터미널에_저마다의_언어로_남는다() {
        phone.allow = true;
        phone.secret = "pw-12345".toCharArray();
        backupPort.left = () -> Texts.get(R.string.import_left_settings, "autoStart");
        assertFalse(run(backup(), "backup import /sdcard/b.pocketopbak").error);
        later.get(0).run();
        assertTrue(CommandStatus.lastJob().contains(Texts.get(R.string.import_left_settings, "autoStart")), CommandStatus.lastJob());
        noKoreanInTerminal("autoStart");
    }

    @Test void 없는_파일은_예약하지_않고_바로_알린다() {
        Commands cs = new Commands();
        FileCommands.add(cs, filePort, jobs());
        Reply r = run(cs, "settings import ~/nope.json");
        assertTrue(r.error && r.text.contains("파일 없음"), r.text);
        assertTrue(later.isEmpty());
    }

    @Test void 글꼴과_테마_파일_가져오기는_없다() {
        // 결정 114: 들어 있는 글꼴·테마 가운데 고른다
        Commands cs = new Commands();
        FileCommands.add(cs, filePort, jobs());
        for (String name : new String[]{"font_import", "theme_import"}) assertTrue(cs.parse(name.replace('_', ' ')).error != null, name);
    }

    // ---- 백업 ----
    final io.github.gjaku1031.pocketop.backup.FakeBackupPort backupPort = new io.github.gjaku1031.pocketop.backup.FakeBackupPort();
    final io.github.gjaku1031.pocketop.backup.BackupRunner backups = new io.github.gjaku1031.pocketop.backup.BackupRunner(backupPort, new io.github.gjaku1031.pocketop.guest.GuestWork());

    Commands backup() { return backup(jobs()); }

    Commands backup(Jobs jobs) {
        Commands cs = new Commands();
        BackupCommands.add(cs, backups, () -> { did.add("restart"); backupPort.did.add("restart"); }, jobs, Fakes.FACTS);
        return cs;
    }

    boolean exported() { return backupPort.did.stream().anyMatch(d -> d.startsWith("export ")); }

    /** 백업이 풀려 있다 (다른 백업을 잡을 수 있다) */
    void free() throws IOException { backups.tryStart(io.github.gjaku1031.pocketop.backup.BackupRunner.Kind.EXPORT).close(); }

    @Test void 백업_내보내기는_폰_허용과_폰에서_받은_비밀번호로만() throws IOException {
        phone.allow = false;
        assertTrue(run(backup(), "backup export").error);
        assertFalse(exported());
        phone.allow = true;
        phone.secret = "correct horse".toCharArray();
        Reply r = run(backup(), "backup export");
        assertFalse(r.error, r.text);
        assertTrue(backupPort.did.contains("export correct horse"), backupPort.did.toString());
        assertTrue(r.text.contains("다운로드/Pocketop/b.pocketopbak"), r.text);
        assertFalse(r.text.contains("correct horse"), "비밀번호는 답에 싣지 않는다");
        assertEquals(2, phone.asked.stream().filter(a -> a.startsWith("secret")).count(), "두 번 받아 견준다");
        free();
    }

    @Test void 짧은_비밀번호와_받지_못한_비밀번호는_내보내지_않고_곧_푼다() throws IOException {
        phone.allow = true;
        phone.secret = "short".toCharArray();
        assertTrue(run(backup(), "backup export").text.contains("8자 이상"));
        free();
        phone.secret = null;
        assertTrue(run(backup(), "backup export").error);
        assertFalse(exported());
        free();
    }

    @Test void 비밀번호를_기다리는_동안_부른_다른_백업은_바로_거절한다() {
        phone.allow = true;
        phone.secret = "correct horse".toCharArray();
        List<Reply> second = new ArrayList<>();
        phone.whileAsking = () -> {
            second.add(run(backup(), "backup export"));
            second.add(run(backup(), "backup import"));
        };
        assertFalse(run(backup(), "backup export").error);
        assertEquals(2, second.size());
        for (Reply r : second) assertTrue(r.error && r.text.startsWith("다른 백업이 실행 중"), r.text);
    }

    @Test void 백업_가져오기는_허용과_비밀번호_뒤에_예약하고_일이_끝날_때까지_쥔다() throws IOException {
        phone.allow = true;
        phone.secret = "pw-12345".toCharArray();
        Reply r = run(backup(), "backup import /sdcard/Download/Pocketop/b.pocketopbak");
        assertTrue(r.text.contains("예약됨"), r.text);
        assertThrows(io.github.gjaku1031.pocketop.failure.ShownFailure.class, () -> backups.tryStart(io.github.gjaku1031.pocketop.backup.BackupRunner.Kind.EXPORT),
                "예약한 일이 돌기 전에도 백업 중이다");
        later.get(0).run();
        assertTrue(backupPort.did.contains("restore /sdcard/Download/Pocketop/b.pocketopbak pw-12345 (잠긴 열쇠 둠)"), backupPort.did.toString());   // 명령(adb)으로 시작한 복원: 리뷰 B1
        assertEquals(List.of("restart"), did);
        free();
    }

    @Test void 가져온_뒤_데스크탑은_앱을_다시_띄우지_않았을_때만_푼다() {
        phone.allow = true;
        phone.secret = "pw-12345".toCharArray();
        run(backup(), "backup import /sdcard/b.pocketopbak");
        later.get(0).run();
        // 다시 띄우면 restart 에서 프로세스가 끝난다. 그 앞에 풀면 죽을 프로세스가 데스크탑을 띄운다 (F-62)
        int restart = backupPort.did.indexOf("restart"), release = backupPort.did.indexOf("release 백업 가져오는 중");
        assertTrue(restart >= 0 && release > restart, backupPort.did.toString());
    }

    @Test void 찾지_못했거나_예약하지_못한_가져오기는_곧_푼다() throws IOException {
        phone.allow = true;
        phone.secret = "pw-12345".toCharArray();
        Reply r = run(backup(), "backup import /없는");
        assertTrue(r.error && r.text.contains("파일 없음"), r.text);
        free();
        Jobs busy = jobs();
        busy.schedule("우분투 교체", job -> "끝");   // 앞서 예약한 일이 아직 돈다
        assertTrue(run(backup(busy), "backup import /sdcard/b.pocketopbak").error);
        free();
    }

    @Test void 할_수_없을_때는_비밀번호를_묻기_전에_알린다() {
        phone.allow = true;
        backupPort.screen = false;
        assertTrue(run(backup(), "backup export").text.contains("Pocketop 화면"));
        assertTrue(phone.asked.stream().noneMatch(a -> a.startsWith("secret")));
    }

    @Test void 풀_자리가_모자란_가져오기는_비밀번호를_묻고_데스크탑을_내리기_전에_알린다() throws IOException {
        phone.allow = true;
        phone.secret = "pw-12345".toCharArray();
        backupPort.noRoom = true;
        Reply r = run(backup(), "backup import /sdcard/b.pocketopbak");
        assertTrue(r.error && r.text.contains("폰 저장 공간 부족"), r.text);
        assertTrue(phone.asked.stream().noneMatch(a -> a.startsWith("secret")));
        assertTrue(later.isEmpty() && backupPort.did.isEmpty(), backupPort.did.toString());
        free();
    }

    // ---- 업데이트 설치 ----
    /** 받아 둔 판이 있는 업데이트 일꾼. 긴 일의 이름은 work (글 번호, 0 이면 없음) */
    private final class ReadyUpdate implements UpdateCommands.Port {
        int work;
        @Override public String status() { return "상태"; }
        @Override public String check() { return "상태"; }
        @Override public String phase() { return "ready"; }
        @Override public int percent() { return 0; }
        @Override public int newVersion() { return 42; }
        @Override public void download() { }
        @Override public String longWork() { return work == 0 ? null : Texts.get(work); }
        @Override public void install() { did.add("install"); }
        @Override public void askInstall(int version) { }
        @Override public void installOver() { }
    }

    @Test void 긴_일이_도는_동안에는_업데이트를_설치하지_않고_무엇이_도는지_답한다() {
        ReadyUpdate update = new ReadyUpdate();
        Commands cs = new Commands();
        UpdateCommands.add(cs, update, jobs());
        update.work = R.string.backup_export_title;
        Reply r = run(cs, "update install");
        assertTrue(r.error, r.text);
        assertEquals("Pocketop 백업 내보내기 후 업데이트 설치 가능", r.text);
        assertTrue(later.isEmpty());

        // 예약한 뒤에 시작된 일도 끊지 않는다
        update.work = 0;
        assertFalse(run(cs, "update install").error);
        update.work = R.string.job_name_base;
        later.get(0).run();
        assertTrue(did.isEmpty(), did.toString());
        assertTrue(told.get(0).contains("우분투 설치 후 업데이트 설치 가능"), told.toString());
        assertFalse(hangul(Texts.inTerminal(CommandStatus::lastJob)), Texts.inTerminal(CommandStatus::lastJob));
    }
}
