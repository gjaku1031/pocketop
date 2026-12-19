package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import io.github.gjaku1031.pocketop.guest.GuestInstall.Job;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 우분투 일이 확장의 저절로 도는 프로그램과 끊긴 확장 일을 어떻게 다루나 (#127). 게스트 스크립트는 여기서 뜨지 못해 일은 늘 실패로 끝난다 */
class GuestInstallProgramsTest {
    @TempDir File files;
    private final List<Runnable> started = new ArrayList<>();
    private final GuestWork work = new GuestWork();
    private final FakePrograms programs = new FakePrograms();
    private boolean extensionBusy;
    private final Context app = new ContextWrapper(null) {
        @Override public File getFilesDir() { return files; }
    };
    private final GuestInstall gi = new GuestInstall(app, () -> { }, started::add, work, () -> extensionBusy, programs);

    private void finish(Job j) {
        assertTrue(gi.start(j, false));
        started.remove(0).run();
        assertNotNull(gi.error());
        assertEquals(new GuestWork.Failure(j.title(), gi.error()), work.failed(), "설정과 알림이 읽는 까닭");
    }

    @Test void 데스크탑을_지우는_동안_내리고_실패해도_다시_띄운다() {
        finish(Job.DESKTOP_REMOVE);
        assertEquals(List.of("down", "up", "work done"), programs.did, "우분투는 꺼진 적이 없다");
    }

    @Test void 데스크탑을_지운_다음_일은_내려_둔_것을_또_풀지_않는다() {
        finish(Job.DESKTOP_REMOVE);
        programs.did.clear();
        finish(Job.REFRESH);
        assertEquals(List.of("changed", "work done"), programs.did);
    }

    /** Wine 을 끄면 그것으로 도는 윈도우 프로그램(카카오톡의 트레이)도 끝나야 한다. 켤 때는 확장이 능력 wine 을 다시 보게 알린다 (결정 107) */
    @Test void Wine_을_끄는_동안_내리고_켜면_바뀌었다고_알린다() {
        finish(Job.WINE_REMOVE);
        assertEquals(List.of("down", "up", "work done"), programs.did);
        programs.did.clear();
        finish(Job.WINE);
        assertEquals(List.of("changed", "work done"), programs.did);
    }

    @Test void 우분투를_멈추면_꺼졌다고_알린다() throws IOException {
        gi.stopGuest(files);
        assertEquals(List.of("ubuntu off"), programs.did);
    }

    /** 자리를 비운 뒤라야 확장 일이 잡을 수 있다 */
    @Test void 미룬_일은_자리를_비운_뒤에_한다() {
        boolean[] free = {false};
        GuestInstall[] self = new GuestInstall[1];
        self[0] = new GuestInstall(app, () -> { }, Runnable::run, work, () -> false, new GuestInstall.Programs() {
            @Override public Runnable hold() { return () -> { }; }
            @Override public void changed() { }
            @Override public void ubuntuOff() { }
            @Override public void workDone() { free[0] = !self[0].running() && work.now() == null; }
        });
        assertTrue(self[0].start(Job.REFRESH, false));
        assertTrue(free[0]);
    }

    @Test void 확장_일이_먼저_잡았으면_끊긴_일의_기록을_남긴다() throws IOException {
        new JobRecord(Job.DESKTOP, false, 1).write(files);
        extensionBusy = true;
        gi.resume();
        assertFalse(gi.running());
        assertEquals(new JobRecord(Job.DESKTOP, false, 1), JobRecord.read(files));
    }

    /** 거꾸로면 확장 되돌리기가 자리를 잡아 끊긴 우분투 일이 이어지지 않는다 */
    @Test void 앱이_뜰_때_우분투_일을_확장_일보다_먼저_잇는다() throws IOException {
        String s = Files.readString(Path.of("src/main/java/io/github/gjaku1031/pocketop/PocketopService.java"), StandardCharsets.UTF_8);
        int ubuntu = s.indexOf(".resumeCut();"), extension = s.indexOf(".recoverAndTell();"), services = s.indexOf(".services().on();");
        assertTrue(ubuntu > 0 && extension > ubuntu && services > extension, ubuntu + " " + extension + " " + services);
    }
}
