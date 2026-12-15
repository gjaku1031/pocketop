package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 백업 진행 module (#480): 한 번에 백업 하나, 데스크탑 내리기·wake lock·머리줄 진행 글을 한 순서로 */
class BackupRunnerTest {
    final GuestWork work = new GuestWork();
    final FakeBackupPort port = new FakeBackupPort();
    final List<String> did = port.did;
    final BackupRunner backups = new BackupRunner(port, work);

    BackupRunner.Source source(String name) { return port.source(name); }

    @Test void 백업을_쥐고_있으면_다른_백업은_바로_거절한다() throws IOException {
        BackupRunner.Run first = backups.tryStart(BackupRunner.Kind.EXPORT);   // 비밀번호를 기다리는 중
        ShownFailure busy = assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.EXPORT));
        assertTrue(busy.getMessage().startsWith("다른 백업이 아직 돌고 있어요"), busy.getMessage());
        assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.IMPORT));
        assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.RESTORE_TEST));
        assertEquals(List.of(), did, "잡기만 했다: 데스크탑·머리줄은 아직 그대로");
        first.close();
    }

    @Test void 확장을_까는_동안은_잡지_못한다() throws IOException {
        port.extensionBusy = true;
        assertTrue(assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.IMPORT)).getMessage().startsWith("확장을 설치하는 중"));
        assertFalse(backups.busy());
        assertNull(work.now(), "거절한 일이 자리를 쥐고 있지 않는다");
        port.extensionBusy = false;
        backups.tryStart(BackupRunner.Kind.IMPORT).close();
    }

    @Test void 잡은_동안만_바쁘다() throws IOException {
        // 종료 타일 (#496): 백업이 도는 동안(비밀번호를 기다리는 때 포함) Pocketop 을 끄지 않는다
        assertFalse(backups.busy());
        BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT);
        assertTrue(backups.busy());
        run.close();
        assertFalse(backups.busy());
    }

    @Test void 비밀번호를_못_받아_놓으면_곧_다시_시작할_수_있다() throws IOException {
        BackupRunner.Run first = backups.tryStart(BackupRunner.Kind.EXPORT);
        first.close();   // 비밀번호를 안 넣었거나 틀림
        BackupRunner.Run second = backups.tryStart(BackupRunner.Kind.EXPORT);
        first.close();   // 늦게 한 번 더 닫아도 새 백업을 풀지 않는다
        assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.IMPORT));
        second.close();
        backups.tryStart(BackupRunner.Kind.IMPORT).close();
    }

    @Test void 내보내기는_데스크탑을_내리고_담고_푼_뒤_결과를_알린다() throws Exception {
        List<String> told = new ArrayList<>();
        String where;
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            where = run.export("pw-12345".toCharArray(), null, told::add);
        }
        assertEquals("다운로드/Pocketop/b.pocketopbak", where);
        assertEquals(List.of(
                "hold 백업 내보내는 중",
                "진행 백업: 준비 중…",
                "로그 export 준비 중…",
                "awake export",
                "programs down",
                "settle",
                "export pw-12345",
                "진행 백업: 담는 중",
                "로그 export 담는 중",
                "asleep export",
                "진행 끝",
                "programs up",
                "release 백업 내보내는 중",
                "안내 백업: 저장했어요: 다운로드/Pocketop/b.pocketopbak"), did);
        assertEquals(List.of("준비 중…", "담는 중"), told, "부른 쪽(MCP Task)에도 진행 줄");
    }

    @Test void 내보내기가_실패해도_데스크탑과_wake_lock_을_풀고_실패를_주황으로_알린다() throws Exception {
        port.exportWork = p -> { throw new ShownFailure("폰 저장 공간이 모자라요"); };
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            assertThrows(ShownFailure.class, () -> run.export("pw-12345".toCharArray(), null, t -> { }));
        }
        assertEquals(List.of(
                "hold 백업 내보내는 중",
                "진행 백업: 준비 중…",
                "로그 export 준비 중…",
                "awake export",
                "programs down",
                "settle",
                "export pw-12345",
                "asleep export",
                "진행 끝",
                "programs up",
                "release 백업 내보내는 중",
                "로그 export 실패: 백업을 내보내지 못했어요: 폰 저장 공간이 모자라요",
                "경고 백업: 백업을 내보내지 못했어요: 폰 저장 공간이 모자라요"), did);
        backups.tryStart(BackupRunner.Kind.EXPORT).close();   // 손잡이를 닫았으니 다시 할 수 있다
    }

    @Test void 영어에서는_진행과_결과가_영어다() throws Exception {
        TestTexts.use("en");
        port.exportWork = p -> { throw new ShownFailure("No space"); };
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            assertThrows(ShownFailure.class, () -> run.export("pw-12345".toCharArray(), null, t -> { }));
        }
        assertTrue(did.contains("진행 Backup: Preparing…"), did.toString());
        assertTrue(did.contains("경고 Backup: Couldn’t export the backup: No space"), did.toString());
        assertTrue(did.contains("로그 export 실패: Couldn’t export the backup: No space"), "로그의 앞말은 언어와 상관없다: " + did);
    }

    @Test void 화면이_없으면_데스크탑을_내릴_수_없어_잡지_않는다() throws IOException {
        port.screen = false;
        ShownFailure f = assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.EXPORT));
        assertTrue(f.getMessage().contains("Pocketop 화면"), f.getMessage());
        assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.IMPORT));
        backups.tryStart(BackupRunner.Kind.RESTORE_TEST).close();   // 시험 풀기는 데스크탑을 내리지 않는다
        port.screen = true;
        backups.tryStart(BackupRunner.Kind.EXPORT).close();   // 거절은 잡은 채로 남지 않았다
    }

    @Test void 취소는_데스크탑이_내려가기를_기다리는_동안만_받는다() throws Exception {
        port.settleInterrupted = true;   // MCP 취소가 1.5초 기다림에 닿음
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            assertThrows(InterruptedException.class, () -> run.export("pw-12345".toCharArray(), null, t -> { }));
        }
        assertFalse(did.stream().anyMatch(d -> d.startsWith("export ")), "담기 전에 그만뒀다");
        assertTrue(did.containsAll(List.of("asleep export", "release 백업 내보내는 중", "진행 끝")), did.toString());
    }

    @Test void 데스크탑을_내린_뒤에_온_취소는_받지_않고_끝까지_돈다() throws Exception {
        Thread caller = Thread.currentThread();
        port.exportWork = p -> {
            caller.interrupt();   // MCP tasks/cancel 은 부른 스레드를 interrupt 한다
            try { Thread.sleep(50); }   // 담는 쪽(게스트 tar 기다리기)에는 닿지 않아야 한다
            catch (InterruptedException e) { throw new java.io.InterruptedIOException("담다가 멈춤"); }
            return "다운로드/Pocketop/b.pocketopbak";
        };
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            assertEquals("다운로드/Pocketop/b.pocketopbak", run.export("pw-12345".toCharArray(), null, t -> { }));
        }
        assertFalse(Thread.interrupted(), "끝까지 돈 뒤 interrupt 표시는 지운다");
        assertTrue(did.contains("안내 백업: 저장했어요: 다운로드/Pocketop/b.pocketopbak"), did.toString());
    }

    @Test void 끝난_뒤에_온_진행_줄은_머리줄에_다시_띄우지_않는다() throws Exception {
        List<Consumer<String>> beat = new ArrayList<>();
        port.exportWork = p -> { beat.add(p); return "다운로드/Pocketop/b.pocketopbak"; };   // Backup 의 진행 타이머가 쥔 길
        List<String> told = new ArrayList<>();
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            run.export("pw-12345".toCharArray(), null, told::add);
        }
        int before = did.size();
        beat.get(0).accept("늦은 줄");
        assertEquals(before, did.size(), did.toString());
        assertFalse(told.contains("늦은 줄"));
    }

    @Test void 백업_중에_화면이_떨어져도_데스크탑은_푼다() throws Exception {
        port.exportWork = p -> { port.screen = false; return "다운로드/Pocketop/b.pocketopbak"; };
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            run.export("pw-12345".toCharArray(), null, t -> { });
        }
        assertTrue(did.contains("release 백업 내보내는 중"), did.toString());
    }

    @Test void 가져오기는_찾은_파일을_손잡이가_쥐고_데스크탑을_내린_채_푼다() throws Exception {
        List<String> told = new ArrayList<>();
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.IMPORT)) {
            assertEquals("/sdcard/b.pocketopbak", run.find("/sdcard/b.pocketopbak"));
            assertTrue(run.encrypted());
            run.restore("pw-12345".toCharArray(), told::add);
        }
        assertEquals(List.of(
                "hold 백업 가져오는 중",
                "진행 백업: 준비 중…",
                "로그 import 준비 중…",
                "awake import",
                "programs down",
                "settle",
                "restore /sdcard/b.pocketopbak pw-12345",
                "진행 백업: 푸는 중",
                "로그 import 푸는 중",
                "asleep import",
                "진행 끝"), did, "성공 알림은 다시 뜬 Pocketop 이 (Jobs.load). 데스크탑과 확장의 프로그램은 내린 채다 (F-62)");
        assertEquals(List.of("준비 중…", "푸는 중"), told);
    }

    @Test void 가져온_뒤_앱을_다시_띄우지_못하면_확장의_프로그램도_한_번만_다시_띄운다() throws Exception {
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.IMPORT)) {
            run.find("/sdcard/b.pocketopbak");
            run.restore("pw-12345".toCharArray(), t -> { });
            did.clear();
            run.showDesktop();
            run.showDesktop();
        }
        assertEquals(1, did.stream().filter("programs up"::equals).count(), did.toString());
        assertTrue(did.contains("release 백업 가져오는 중"), did.toString());
    }

    @Test void 가져오기_실패는_주황으로_알리고_던진다() throws Exception {
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.IMPORT)) {
            run.find("/깨진");
            assertThrows(ShownFailure.class, () -> run.restore("pw-12345".toCharArray(), t -> { }));
        }
        assertTrue(did.contains("경고 백업: 백업을 가져오지 못했어요: 비밀번호가 틀렸어요"), did.toString());
        assertTrue(did.contains("release 백업 가져오는 중"), did.toString());
    }

    @Test void 시험_풀기는_데스크탑을_내리지_않고_로그로만_말한다() throws Exception {
        port.last = source("방금 내보낸 파일");
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.RESTORE_TEST)) {
            assertEquals("방금 내보낸 파일", run.findLastExport());
            run.restore("pw-12345".toCharArray(), t -> { });
        }
        assertEquals(List.of("restore 방금 내보낸 파일 pw-12345 (시험)", "로그 restoretest 푸는 중"), did);
    }

    @Test void 내보낸_파일이_없으면_시험_풀기를_하지_않는다() throws IOException {
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.RESTORE_TEST)) {
            ShownFailure f = assertThrows(ShownFailure.class, run::findLastExport);
            assertEquals("내보낸 파일 없음 (먼저 gui export)", f.getMessage());
        }
    }

    @Test void 데스크탑_풀기가_던져도_진행_글은_끝나고_원래_실패가_남는다() throws Exception {
        port.releaseFails = true;
        port.exportWork = p -> { throw new ShownFailure("폰 저장 공간이 모자라요"); };
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            ShownFailure f = assertThrows(ShownFailure.class, () -> run.export("pw-12345".toCharArray(), null, t -> { }));
            assertEquals("폰 저장 공간이 모자라요", f.getMessage(), "풀기 실패가 원래 실패를 가리지 않는다");
        }
        assertTrue(did.contains("진행 끝"), did.toString());
        assertTrue(did.contains("경고 백업: 백업을 내보내지 못했어요: 폰 저장 공간이 모자라요"), did.toString());
        assertTrue(did.contains("로그 export 실패: 백업을 내보내지 못했어요: 폰 저장 공간이 모자라요"), did.toString());
        assertTrue(did.stream().anyMatch(d -> d.startsWith("로그 export 데스크탑 다시 띄우기 실패: ")), did.toString());
    }

    @Test void 데스크탑_풀기만_실패하면_저장은_그대로_알리고_풀기_실패는_로그로() throws Exception {
        port.releaseFails = true;
        try (BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.EXPORT)) {
            assertEquals("다운로드/Pocketop/b.pocketopbak", run.export("pw-12345".toCharArray(), null, t -> { }));
        }
        assertTrue(did.contains("진행 끝"), did.toString());
        assertTrue(did.contains("안내 백업: 저장했어요: 다운로드/Pocketop/b.pocketopbak"), did.toString());
        assertTrue(did.stream().anyMatch(d -> d.startsWith("로그 export 데스크탑 다시 띄우기 실패: ")), did.toString());
    }
}
