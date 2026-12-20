package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import io.github.gjaku1031.pocketop.backup.BackupRunner;
import io.github.gjaku1031.pocketop.backup.FakeBackupPort;
import io.github.gjaku1031.pocketop.backup.LastBackup;

/** 우분투 일은 하나씩, 죽으면 이어서 (#17) */
class GuestWorkTest {
    @TempDir File files;
    private final GuestWork work = new GuestWork();
    private final GuestInstall install = new GuestInstall(null, () -> { }, r -> { }, work, () -> { });
    private final BackupRunner backups = new BackupRunner(new FakeBackupPort(), work);

    @Test void 까는_동안에는_백업을_거절하고_무엇이_도는지_말한다() {
        assertTrue(install.start(GuestInstall.Job.BASE, true));
        ShownFailure f = assertThrows(ShownFailure.class, () -> backups.tryStart(BackupRunner.Kind.EXPORT));
        assertTrue(f.getMessage().contains("우분투 설치"), f.getMessage());
        assertFalse(backups.busy());
    }

    @Test void 백업하는_동안에는_깔지_않고_끝나면_깐다() throws Exception {
        BackupRunner.Run run = backups.tryStart(BackupRunner.Kind.IMPORT);
        assertFalse(install.start(GuestInstall.Job.REFRESH, true));
        assertFalse(install.running());
        run.close();
        run.close();
        assertNull(work.now());
        assertTrue(install.start(GuestInstall.Job.REFRESH, true));
        run.close();   // 늦게 닫아도 남의 자리를 풀지 않는다
        assertEquals("우분투 갱신", work.now());
    }

    @Test void 일이_시작되고_끝나면_알린다() {
        List<String> told = new ArrayList<>();
        work.addObserver(() -> told.add(String.valueOf(work.now())));
        work.take(io.github.gjaku1031.pocketop.R.string.ubuntu_refresh_title);
        work.take(io.github.gjaku1031.pocketop.R.string.ubuntu_refresh_title);
        work.free();
        assertEquals(List.of("우분투 갱신", "null"), told);
    }

    @Test void 안_된_까닭은_끝을_알릴_때_읽히고_다음_일이_시작되면_없어진다() throws Exception {
        List<String> told = new ArrayList<>();
        work.addObserver(() -> told.add(work.failed() == null ? "-" : work.failed().title() + ": " + work.failed().why()));
        FakeBackupPort port = new FakeBackupPort();
        BackupRunner failing = new BackupRunner(port, work);
        try (BackupRunner.Run run = failing.tryStart(BackupRunner.Kind.EXPORT)) {
            port.screen = false;   // 비밀번호를 받는 사이 화면이 없어졌다
            assertThrows(ShownFailure.class, () -> run.export("12345678".toCharArray(), null, t -> { }));
        }
        assertEquals(2, told.size());
        assertEquals("-", told.get(0));
        assertTrue(told.get(1).startsWith("Pocketop 백업 내보내기: "), told.get(1));
        assertTrue(install.start(GuestInstall.Job.REFRESH, true));
        assertNull(work.failed());
    }

    @Test void 도는_일의_기록은_그대로_읽히고_깨졌으면_없는_것이다() throws Exception {
        assertNull(JobRecord.read(files));
        for (boolean keep : new boolean[]{true, false}) {
            JobRecord r = new JobRecord(GuestInstall.Job.BASE, keep, 2);
            r.write(files);
            assertEquals(r, JobRecord.read(files));
        }
        Files.writeString(JobRecord.file(files).toPath(), "NOPE true");
        assertNull(JobRecord.read(files));
        Files.writeString(JobRecord.file(files).toPath(), "BASE fal 1");
        assertTrue(JobRecord.read(files).keepHome(), "또렷하지 않으면 홈을 지운다고 읽지 않는다");
        JobRecord.clear(files);
        assertFalse(JobRecord.file(files).exists());
    }

    @Test void 마지막_백업은_달력의_날로_센다() {
        ZoneId z = ZoneId.of("Asia/Seoul");
        long now = ZonedDateTime.of(2026, 12, 12, 0, 10, 0, 0, z).toInstant().toEpochMilli();
        assertEquals("아직 없음", LastBackup.text(0, now, z));
        assertEquals("오늘", LastBackup.text(now - 60_000, now, z));
        assertEquals("어제", LastBackup.text(now - 20 * 60_000, now, z));
        assertEquals("3일 전", LastBackup.text(now - 3 * 86_400_000L, now, z));
        assertEquals("오늘", LastBackup.text(now + 60_000, now, z), "시계가 뒤로 갔을 때");
        TestTexts.use("en");
        assertEquals("3 days ago", LastBackup.text(now - 3 * 86_400_000L, now, z));
    }
}
