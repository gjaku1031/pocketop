package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import io.github.gjaku1031.pocketop.guest.GuestInstall.Job;
import io.github.gjaku1031.pocketop.setup.UbuntuStep;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** 우분투 일이 도중에 죽은 뒤 다시 뜬 앱 (#17): 지우는 일을 옛 허락으로 다시 시작하지 않는다. 멈추기도 바꿔 넣기 전까지만 */
class GuestInstallResumeTest {
    @TempDir File files;
    private final List<Runnable> started = new ArrayList<>();
    private final GuestWork work = new GuestWork();
    private final Context app = new ContextWrapper(null) {
        @Override public File getFilesDir() { return files; }
    };
    private final GuestInstall gi = new GuestInstall(app, () -> { }, started::add, work, () -> false, new FakePrograms());

    private void left(Job j, boolean keepHome, int tries) throws IOException { new JobRecord(j, keepHome, tries).write(files); }

    private void put(String rel) throws IOException {
        File f = new File(files, rel);
        Files.createDirectories(f.getParentFile().toPath());
        Files.writeString(f.toPath(), "x");
    }

    @Test void 바꿔_넣기_전에_끊긴_다시_설치는_이어서_하지_않고_알린다() throws IOException {
        put("linuxfs/home/ubuntu/work.txt");
        put("linuxfs.new/usr/bin/bash");
        for (boolean keepHome : new boolean[]{true, false}) {
            left(Job.BASE, keepHome, 1);
            String told = gi.resume();
            assertTrue(told.contains("끊겼어요") && told.contains("다시 해 주세요"), told);
            assertTrue(told.contains(gi.error()), "설정 화면에도 같은 까닭");
            assertEquals(List.of(), started);
            assertFalse(gi.running());
            assertNull(work.now());
            assertNull(gi.resume(), "한 번만 알린다");
        }
        assertTrue(new File(files, "linuxfs/home/ubuntu/work.txt").exists());
    }

    @Test void 망가진_우분투도_있는_것이라_이어서_지우지_않는다() throws IOException {
        Files.createDirectories(new File(files, "linuxfs/home/ubuntu").toPath());
        left(Job.BASE, false, 1);
        assertTrue(gi.replaces());
        assertTrue(gi.resume().contains("끊겼어요"));
        assertEquals(List.of(), started);
    }

    @Test void 되돌린_바꿔_넣기도_이어서_하지_않는다() throws IOException {
        put(GuestInstall.SWAP_MARK);
        put("linuxfs.install-old/home/ubuntu/work.txt");
        left(Job.BASE, false, 1);
        assertEquals(GuestInstall.Recovered.RESTORED, GuestInstall.recoverSwap(files, false));   // 앱이 뜰 때 먼저 한다
        assertTrue(gi.resume().contains("끊겼어요"));
        assertEquals(List.of(), started);
    }

    @Test void 바꿔_넣기가_시작된_뒤면_처음부터가_아니라_남은_것만_이어서_한다() throws IOException {
        put("linuxfs/usr/bin/bash");
        put(GuestInstall.SWAP_MARK);
        left(Job.BASE, false, 1);
        assertNull(gi.resume());
        assertEquals(1, started.size());
        assertEquals(Job.REFRESH, gi.job());
    }

    @Test void 처음_설치와_다른_일은_이어서_한다() throws IOException {
        left(Job.BASE, true, 1);   // 쓰던 우분투가 없다: 지울 것이 없다
        assertNull(gi.resume());
        assertEquals(Job.BASE, gi.job());

        put("linuxfs/usr/bin/bash");
        GuestInstall next = new GuestInstall(app, () -> { }, started::add, new GuestWork(), () -> false, new FakePrograms());
        left(Job.DESKTOP, false, 2);
        assertNull(next.resume());
        assertEquals(Job.DESKTOP, next.job());
        assertEquals(2, started.size());
    }

    @Test void 세_번_끊기면_그만두고_알린다() throws IOException {
        left(Job.DESKTOP, false, JobRecord.MAX_TRIES);
        assertTrue(gi.resume().contains("여러 번 끊겨서"));
        assertEquals(List.of(), started);
        assertNull(JobRecord.read(files));
    }

    @Test void 다시_설치는_바꿔_넣기_전까지만_멈춘다() throws IOException {
        assertFalse(gi.cancelReplace(), "도는 일이 없다");
        gi.start(Job.BASE, false);
        assertTrue(gi.replaceStoppable());
        gi.noReturn();
        assertFalse(gi.replaceStoppable());
        assertFalse(gi.cancelReplace());
    }

    @Test void 받아들인_멈춤_뒤에는_바꿔_넣지_않는다() {
        gi.start(Job.BASE, false);
        assertTrue(gi.cancelReplace());
        assertThrows(Fetch.Cancelled.class, gi::noReturn);
    }

    @Test void 멈추기는_다른_일을_멈추지_않는다() {
        gi.start(Job.DESKTOP, false);
        assertFalse(gi.cancelReplace());
        assertTrue(gi.cancellable());
    }

    @Test void 디버그로_자리가_모자란_척한다() {
        assertTrue(gi.debug("free 100").contains("100 MB"));
        assertEquals(100L << 20, gi.freeBytes());
        assertTrue(gi.freeBytes() < GuestManifest.STAGE1_FREE);
        assertTrue(gi.debug("free 많이").startsWith("쓰는 법"));
        assertEquals(100L << 20, gi.freeBytes());
    }

    /** 가이드의 단추는 막히지만 (UbuntuStepTest) 이어서 하기와 다시 설치는 다른 길로 온다: 일 자체도 받기 전에 멈춘다 (#24) */
    @Test void 자리가_모자라면_아무것도_받지_않고_필요한_양을_말한다() throws IOException {
        gi.debug("free 100");
        assertEquals(UbuntuStep.SHORT, UbuntuStep.of(gi.running(), gi.replaces(), false, false, gi.freeBytes(), GuestManifest.STAGE1_FREE));
        assertTrue(gi.start(Job.BASE, false));
        started.remove(0).run();
        assertFalse(gi.finishedOk());
        assertTrue(gi.error().contains("700 MB 가 필요한데 100 MB"), gi.error());
        assertFalse(new File(files, "guest-dl").exists());
        assertFalse(gi.replaces(), "우분투 폴더를 만들지 않았다");
        assertNull(work.now());

        gi.debug("free off");
        assertNotEquals(100L << 20, gi.freeBytes());
    }

    @Test void 자리가_모자란_다시_설치는_있는_우분투를_그대로_둔다() throws IOException {
        put("linuxfs/home/ubuntu/work.txt");
        gi.debug("free 100");
        assertTrue(gi.start(Job.BASE, false));
        started.remove(0).run();
        assertTrue(gi.error().contains("700 MB"), gi.error());
        assertTrue(new File(files, "linuxfs/home/ubuntu/work.txt").exists());
    }
}
