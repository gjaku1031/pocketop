package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import static io.github.gjaku1031.pocketop.guest.InstallBench.KWIN;
import static io.github.gjaku1031.pocketop.guest.InstallBench.SETUP;
import static io.github.gjaku1031.pocketop.guest.InstallBench.TRIES;
import static io.github.gjaku1031.pocketop.guest.InstallBench.WINE;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestInstall.Job;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 깔린 우분투를 이 판에 맞추는 셋(GPU 드라이버·KWin·Wine)이 설치 일과 맞물리는 차례. 차례가 틀리면 데스크톱이 열리지 않거나 두 일이 겹친다.
 * 무엇을 할지의 규칙은 TurnipUpdateTest·KwinUpdateTest·WineFinishTest 가 본다. " *" 는 설치 일이 도는 중(active)이라는 표시다 ({@link InstallBench})
 */
class AfterInstallTest {
    /** 끝나지 않는 데스크톱 */
    private static final int FOREVER = Integer.MAX_VALUE;
    private static final String KWIN_STORE = "kwin-update", WINE_STORE = "wine-finish";

    @TempDir File files;
    private InstallBench b;

    @BeforeEach void ubuntu() throws IOException { b = new InstallBench(files); }

    @AfterEach void clean() { InstallBench.close(); }

    private void check() {
        b.gi.checksAfterStart();
        b.drain();
    }

    private String status() { return b.gi.debug("status"); }

    private void assertNoted(int text, Object... args) { assertTrue(status().contains(Texts.get(text, args)), status()); }

    private String driver() { return TurnipUpdate.installed(b.root); }

    // ================= 앱이 뜰 때의 확인 셋 =================
    @Test void 맞출_것이_없으면_아무_일도_하지_않는다() {
        check();
        assertEquals(List.of(), b.events);
        assertFalse(b.gi.wineFinishNeeded());
    }

    @Test void 확인은_드라이버_KWin_Wine_차례다() throws IOException {
        b.inline = true;
        b.oldDriver();
        b.oldKwin();
        b.halfWine();
        b.gi.checksAfterStart();
        assertEquals(List.of("take DRIVER", "free",
                "close KWIN", "take KWIN", "run " + KWIN + " *", "open KWIN *", "free",
                "close WINE_FINISH", "take WINE_FINISH", "run " + WINE + " --finish *", "open WINE_FINISH *", "free"), b.events);
        assertEquals(GuestManifest.TURNIP.name, driver());
    }

    @Test void 셋이_겹치면_한_번에_하나만_하고_나머지는_저마다_미룬다() throws IOException {
        b.oldDriver();
        b.oldKwin();
        b.halfWine();
        b.gi.checksAfterStart();   // 앞의 둘은 받으러 가고, 받을 것이 없는 Wine 이 먼저 줄을 잡는다
        assertEquals(Job.WINE_FINISH, b.gi.job());
        b.worker.poll().run();   // 드라이버를 다 받음
        assertNoted(R.string.driver_busy);
        b.worker.poll().run();   // KWin 을 다 받음
        assertNoted(R.string.kwin_busy);
        assertEquals(List.of("close WINE_FINISH", "take WINE_FINISH"), b.take());
        b.drain();
        assertEquals(List.of("run " + WINE + " --finish *", "open WINE_FINISH *", "free", "thread pocketop-kwin-check"), b.take());
        b.threads.poll().run();
        b.drain();
        assertEquals(List.of("close KWIN", "take KWIN", "run " + KWIN + " *", "open KWIN *", "free"), b.events);
        assertEquals(InstallBench.OLD_DRIVER, driver(), "드라이버는 다음에 앱이 뜰 때");
    }

    // ================= 일이 끝나는 차례 =================
    @Test void 끝나면_붙잡음을_풀고_내리고_자리를_비우고_알린_다음_미룬_일을_시작한다() throws IOException {
        b.oldKwin();
        b.halfWine();
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));
        b.gi.checksAfterStart();
        Runnable job = b.worker.poll();
        b.drain();
        assertEquals(List.of("take DESKTOP_REMOVE"), b.take(), "다른 일이 도는 동안에는 데스크톱을 붙잡지 않는다");
        assertTrue(b.gi.wineFinishNeeded(), "기다리는 동안 '다시 시도' 를 권한다");

        List<String> last = new ArrayList<>();
        b.gi.addListener(() -> { if (!b.gi.running()) b.events.add("changed"); });
        b.work.addObserver(() -> { if (b.work.now() == null) last.add(JobRecord.read(files) + " " + b.gi.step() + b.gi.total()); });
        job.run();
        assertEquals(List.of("run pocketop-desktop-remove *", "free", "changed", "thread pocketop-wine-finish", "thread pocketop-kwin-check"), b.events);
        assertEquals(List.of("null 0"), last, "자리를 비우기 전에 이어 할 기록과 단계를 지운다");
    }

    @Test void 실패해도_같은_차례로_끝나고_까닭이_자리를_비울_때_보인다() throws IOException {
        b.codes.put(KWIN, 1);
        b.codes.put(WINE, 1);
        b.oldKwin();
        check();
        assertEquals(List.of("close KWIN", "take KWIN", "run " + KWIN + " *", "open KWIN *", "free 실패"), b.take());
        assertFalse(b.gi.finishedOk());
        assertNoted(R.string.kwin_failed, b.gi.error());

        b.halfWine();
        assertNull(b.gi.wineFinishRetry());
        b.drain();
        assertEquals(List.of("close WINE_FINISH", "take WINE_FINISH", "run " + WINE + " --finish *", "open WINE_FINISH *", "free 실패"), b.events);
        assertTrue(b.gi.wineFinishNeeded());
    }

    @Test void 제_일이_끝난_뒤에는_저절로_다시_하지_않는다() throws IOException {
        b.oldKwin();
        new JobRecord(Job.KWIN, false, 1).write(files);
        assertNull(b.gi.resume());
        b.gi.checksAfterStart();
        Runnable job = b.worker.poll();
        b.drain();   // 이어서 하는 KWIN 이 줄을 잡고 있어 그 뒤로 미룬다
        assertNoted(R.string.kwin_busy);
        job.run();
        assertEquals(List.of("take KWIN", "close KWIN *", "run " + KWIN + " *", "open KWIN *", "free"), b.events);
    }

    @Test void 백업이_줄을_잡고_있으면_붙잡은_것을_바로_푼다() throws IOException {
        b.oldKwin();
        b.halfWine();
        b.work.take(R.string.job_name_base);
        b.take();
        check();
        assertEquals(List.of("close WINE_FINISH", "open WINE_FINISH", "close KWIN", "open KWIN"), b.events);
        assertEquals(0, b.stored(WINE_STORE, TRIES), "하지 못한 것은 세지 않는다");
        assertNull(b.stored(KWIN_STORE, TRIES));
        assertTrue(b.gi.wineFinishNeeded());
        assertNoted(R.string.kwin_busy);
    }

    // ================= 데스크톱이 떠 있을 때 =================
    @Test void 데스크톱이_떠_있으면_닫지_않고_다시_띄우기_직전에_KWin_부터_하나씩_한다() throws IOException {
        b.oldDriver();
        b.oldKwin();
        b.halfWine();
        b.desktopLooks = FOREVER;
        check();
        assertEquals(List.of("defer", "defer"), b.take());
        assertNoted(R.string.driver_wait_desktop);
        assertNoted(R.string.kwin_wait_desktop);
        assertFalse(b.gi.wineFinishNeeded(), "미룬 것은 못 한 것이 아니다");

        b.desktopLooks = 0;
        assertTrue(b.gi.beforeDesktop());
        assertEquals(List.of("close KWIN", "take KWIN"), b.take(), "데스크톱을 열기 전에 붙잡는다");
        b.drain();
        assertEquals(List.of("run " + KWIN + " *", "open KWIN *", "free"), b.take());

        assertTrue(b.gi.beforeDesktop());
        b.drain();
        assertEquals(List.of("close WINE_FINISH", "take WINE_FINISH", "run " + WINE + " --finish *", "open WINE_FINISH *", "free"), b.take());
        assertFalse(b.gi.beforeDesktop(), "남은 것이 없으면 데스크톱을 바로 연다");
        assertEquals(List.of(), b.events);
    }

    @Test void 띄우기_직전의_Wine_은_데스크톱도_꾸러미도_다시_보지_않는다() throws IOException {
        b.halfWine();
        b.desktopLooks = 1;
        check();
        assertEquals(List.of("defer"), b.take());

        // 메인 스레드다: 막 끈 데스크톱이 아직 덜 끝났어도 또 미루지 않고, dpkg 상태는 미룰 때 본 것을 쓴다
        b.desktopLooks = FOREVER;
        assertTrue(new File(b.root, "var/lib/dpkg/status").delete());
        assertTrue(b.gi.beforeDesktop());
        assertEquals(List.of("close WINE_FINISH", "take WINE_FINISH"), b.events);
        assertEquals(FOREVER, b.desktopLooks);
    }

    @Test void 띄우기_직전에_다른_일이_돌면_KWin_은_그_일_뒤로_미룬다() throws IOException {
        b.oldKwin();
        b.desktopLooks = FOREVER;
        check();
        b.desktopLooks = 0;
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));
        assertFalse(b.gi.beforeDesktop());
        b.take();
        b.drain();
        assertEquals(List.of("run pocketop-desktop-remove *", "free", "thread pocketop-kwin-check"), b.events);
    }

    @Test void 막_끈_데스크톱이_끝나기를_기다렸다_바꾼다() throws IOException {
        b.oldKwin();
        b.desktopLooks = 1;
        check();
        b.desktopLooks = 3;
        assertTrue(b.gi.beforeDesktop());
        b.drain();
        assertEquals(1500, b.slept, "0.5초마다 다시 본다");
        assertEquals(List.of(KWIN), b.scripts());
    }

    @Test void 데스크톱이_끝나지_않으면_15초_뒤에_열고_다음으로_미룬다() throws IOException {
        b.oldKwin();
        b.desktopLooks = 1;
        check();
        b.take();
        b.desktopLooks = FOREVER;
        assertTrue(b.gi.beforeDesktop());
        b.drain();
        assertEquals(15_000, b.slept);
        assertEquals(List.of("close KWIN", "take KWIN", "defer *", "open KWIN *", "free"), b.take());
        assertNull(b.stored(KWIN_STORE, TRIES), "해 보지 않은 것은 세지 않는다");
        b.desktopLooks = 0;
        assertTrue(b.gi.beforeDesktop(), "다음에 띄울 때 다시 한다");
    }

    @Test void 다른_일의_끝에서는_데스크톱을_기다리지_않는다() throws IOException {
        b.oldDriver();
        b.oldKwin();
        b.desktopLooks = FOREVER;
        assertTrue(b.gi.start(Job.REFRESH, false));
        b.drain();
        assertEquals(0, b.slept);
        assertTrue(b.gi.finishedOk());
        assertNoted(R.string.driver_wait_desktop);
        assertNoted(R.string.kwin_wait_desktop);
        assertEquals(List.of("take REFRESH", "run " + SETUP + " *", "free", "thread pocketop-kwin-check"), b.take());
        b.threads.poll().run();
        b.drain();
        assertEquals(List.of("defer"), b.events);
    }

    // ================= 끊긴 뒤 이어 하기 =================
    @Test void 이어서_하는_KWin_은_깔기_전에_데스크톱을_다시_붙잡는다() throws IOException {
        b.oldKwin();
        new JobRecord(Job.KWIN, false, 1).write(files);
        assertNull(b.gi.resume());
        b.drain();
        assertEquals(List.of("take KWIN", "close KWIN *", "run " + KWIN + " *", "open KWIN *", "free"), b.events);
        assertFalse(b.kwinDeb().exists(), "깔고 나면 받은 것을 치운다");
    }

    @Test void 받아_둔_것이_없으면_이어서_하지_않고_데스크톱을_연다() throws IOException {
        b.oldDriver();
        b.oldKwin();
        assertTrue(b.kwinDeb().delete());
        new JobRecord(Job.KWIN, false, 1).write(files);
        assertNull(b.gi.resume());
        b.drain();
        assertEquals(List.of("take KWIN", "close KWIN *", "open KWIN *", "free"), b.take());

        Trees.removeTree(new File(files, "guest-dl/driver"));
        new JobRecord(Job.DRIVER, false, 1).write(files);
        assertNull(b.gi.resume());
        b.drain();
        assertEquals(List.of("take DRIVER", "free"), b.events);
        assertEquals(InstallBench.OLD_DRIVER, driver());
    }

    @Test void 이어서_하는_Wine_은_붙잡지_않고_마저_깐다() throws IOException {
        b.halfWine();
        new JobRecord(Job.WINE_FINISH, false, 1).write(files);
        assertNull(b.gi.resume());
        b.drain();
        assertEquals(List.of("take WINE_FINISH", "run " + WINE + " --finish *", "free"), b.events);
        assertEquals(1, b.stored(WINE_STORE, TRIES));
    }

    // ================= 붙잡는 한도와 '나중에' =================
    @Test void 한도가_지나면_데스크톱을_열고_일은_이어진다() throws IOException {
        b.oldKwin();
        b.during.put(KWIN, () -> {
            assertEquals(10_000, b.laterMs);
            b.clock = WineFinish.LIMIT_MS - 1;
            b.later.poll().run();
            assertEquals(List.of("close KWIN", "take KWIN", "run " + KWIN + " *"), b.take());
            b.clock = WineFinish.LIMIT_MS;
            b.later.poll().run();
            assertEquals(List.of("open KWIN *"), b.take());
            assertTrue(b.later.isEmpty(), "더 보지 않는다");
        });
        check();
        assertNull(b.gi.error());
        assertEquals(List.of("free"), b.events, "두 번 열지 않는다");
    }

    @Test void 나중에를_누르면_데스크톱만_열고_까는_것은_끝까지_간다() throws IOException {
        b.halfWine();
        assertFalse(b.gi.wineFinishLater(), "도는 것이 없다");
        b.during.put(WINE, () -> {
            assertTrue(b.gi.wineFinishing() && b.gi.wineFinishHolding());
            assertTrue(b.gi.wineFinishLater());
            assertFalse(b.gi.wineFinishHolding());
            assertFalse(b.gi.wineFinishLater(), "이미 열었다");
        });
        check();
        assertEquals(List.of("close WINE_FINISH", "take WINE_FINISH", "run " + WINE + " --finish *", "open WINE_FINISH *", "free"), b.events);
        assertTrue(b.gi.finishedOk());
        assertFalse(b.gi.wineFinishing());
        b.later.poll().run();
        assertTrue(b.later.isEmpty(), "풀었으면 한도를 더 보지 않는다");
    }

    // ================= 다른 일의 끝에 함께 =================
    @Test void 우분투_갱신은_준비_드라이버_KWin_차례다() throws IOException {
        b.oldDriver();
        b.oldKwin();
        List<String> seen = new ArrayList<>();
        b.during.put(SETUP, () -> seen.add(driver()));
        b.during.put(KWIN, () -> seen.add(driver()));
        assertTrue(b.gi.start(Job.REFRESH, false));
        b.drain();
        assertEquals(List.of("take REFRESH", "run " + SETUP + " *", "run " + KWIN + " *", "free"), b.events, "붙잡지 않는다: 갱신은 그 앞에서 데스크톱을 내린다");
        assertEquals(List.of(InstallBench.OLD_DRIVER, GuestManifest.TURNIP.name), seen);
    }

    @Test void 데스크톱_설치는_KWin_다음에_Wine_이고_Wine_이_안_돼도_된_것이다() throws IOException {
        b.oldKwin();
        b.halfWine();
        b.codes.put(WINE, 1);
        b.gi.debug("free 100000");
        b.driverZip(new File(files, "guest-dl"));
        b.desktopFiles();
        assertTrue(b.gi.start(Job.DESKTOP, false));
        b.drain();
        assertNull(b.gi.error());
        assertEquals(List.of("pocketop-removed-apps", "pocketop-desktop-install", KWIN, WINE), b.scripts());
        assertTrue(b.gi.finishedOk());
        assertTrue(b.gi.wineFinishNeeded(), "'다시 시도' 가 남는다");
        assertNull(b.stored(WINE_STORE, TRIES), "함께 까는 것은 세지 않는다");
    }

    /** 받아 둔 드라이버가 없으므로, 바꾸려 들었으면 받기에서 실패한다 */
    @Test void 드라이버_1_8_0_을_쓰던_폰은_앱이_뜰_때도_갱신해도_다시_깔아도_그대로다() throws IOException {
        b.online = false;
        b.driver("DD-Turnip-v1.8.0");
        b.put(TurnipUpdate.LIB, "1.8.0 so");
        check();
        assertEquals(List.of(), b.take(), "앱이 뜰 때");
        assertTrue(b.gi.start(Job.REFRESH, false));
        b.drain();
        assertNull(b.gi.error());
        b.gi.debug("free 100000");
        b.desktopFiles();
        assertTrue(b.gi.start(Job.DESKTOP, false));
        b.drain();
        assertNull(b.gi.error());
        assertEquals("DD-Turnip-v1.8.0", driver());
        assertEquals("1.8.0 so", Files.readString(new File(b.root, TurnipUpdate.LIB).toPath()));
    }

    @Test void 끝에_함께_하는_KWin_이_안_돼도_갱신은_된_것이다() throws IOException {
        b.oldKwin();
        b.codes.put(KWIN, 1);
        assertTrue(b.gi.start(Job.REFRESH, false));
        b.drain();
        assertTrue(b.gi.finishedOk());
        assertNull(b.gi.error());
        assertTrue(status().contains(Texts.get(R.string.install_script_failed, KWIN, 1)), status());
        assertEquals(1, b.stored(KWIN_STORE, TRIES));
        assertEquals(List.of(), List.copyOf(b.threads), "저절로 다시 하지 않는다");
    }

    // ================= 해 본 수 =================
    @Test void KWin_은_앱의_판마다_세_번까지_하고_되면_지운다() throws IOException {
        b.oldKwin();
        b.codes.put(KWIN, 1);
        for (int i = 1; i <= 3; i++) {
            b.restart();
            check();
            assertEquals(List.of(KWIN), b.scripts());
            assertEquals(i, b.stored(KWIN_STORE, TRIES));
        }
        b.restart();
        check();
        assertEquals(List.of(), b.events);
        assertNoted(R.string.kwin_gave_up);

        b.put("var/lib/pocketop/kwin-installing", "");
        b.codes.clear();
        b.restart();
        check();
        assertEquals(List.of(KWIN), b.scripts(), "까는 도중에 끊긴 것은 세 번을 넘어도 마저 한다");
        assertNull(b.stored(KWIN_STORE, TRIES));
    }

    @Test void 다른_apt_가_잠그고_있으면_세지_않고_다음에_띄울_때_한다() throws IOException {
        b.oldKwin();
        b.codes.put(KWIN, 75);
        check();
        assertEquals(List.of("close KWIN", "take KWIN", "run " + KWIN + " *", "defer *", "open KWIN *", "free"), b.events);
        assertEquals(0, b.stored(KWIN_STORE, TRIES));
        assertTrue(b.gi.finishedOk());
        assertNoted(R.string.kwin_busy);
        b.codes.clear();
        assertTrue(b.gi.beforeDesktop());
    }

    @Test void Wine_은_앱의_판마다_세_번까지_하고_다시_시도는_따지지_않는다() throws IOException {
        b.halfWine();
        b.codes.put(WINE, 1);
        for (int i = 1; i <= 3; i++) {
            b.restart();
            check();
            check();   // 같은 실행에서는 저절로 다시 하지 않는다
            assertEquals(List.of(WINE + " --finish"), b.scripts());
            assertEquals(i, b.stored(WINE_STORE, TRIES));
        }
        b.restart();
        check();
        assertEquals(List.of(), b.events);
        assertTrue(b.gi.wineFinishNeeded());

        b.codes.clear();
        assertNull(b.gi.wineFinishRetry());
        b.drain();
        assertTrue(b.gi.finishedOk());
        assertFalse(b.gi.wineFinishNeeded());
        assertEquals(4, b.stored(WINE_STORE, TRIES), "되어도 지우지 않는다");
    }

    @Test void 깔린_Wine_의_판이_다르면_그만두고_다시_시도는_처음부터_깐다() throws IOException {
        b.halfWine();
        b.codes.put(WINE, WineFinish.CANNOT);
        check();
        assertEquals(Texts.get(R.string.wine_finish_switch), b.gi.error());
        assertEquals(WineFinish.MOST, b.stored(WINE_STORE, TRIES));
        assertEquals(true, b.stored(WINE_STORE, "cannot"));

        b.codes.clear();
        b.restart();
        assertNull(b.gi.wineFinishRetry());
        b.drain();
        assertEquals(List.of(WINE), b.scripts(), "--finish 가 아니다");
        assertNull(b.stored(WINE_STORE, "cannot"));
    }

    @Test void 시작하지_못한_Wine_은_까닭을_말하고_세지_않는다() throws IOException {
        b.halfWine();
        b.online = false;
        assertEquals(Texts.get(R.string.wine_finish_offline), b.gi.wineFinishRetry());
        b.online = true;
        assertTrue(b.gi.start(Job.DESKTOP_REMOVE, false));
        assertNotNull(b.gi.wineFinishRetry());
        assertNull(b.stored(WINE_STORE, TRIES));
        b.drain();
        assertEquals(List.of("take DESKTOP_REMOVE", "run pocketop-desktop-remove *", "free", "thread pocketop-wine-finish"), b.take());
        b.threads.poll().run();
        b.drain();
        assertEquals(List.of(WINE + " --finish"), b.scripts(), "그 일이 끝나면 저절로 한다");
    }
}
