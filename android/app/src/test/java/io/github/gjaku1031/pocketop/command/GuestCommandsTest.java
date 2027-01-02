package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestRun;
import io.github.gjaku1031.pocketop.guest.GuestRunsForTest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Job;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Loss;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Plan;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 우분투 명령 (#17): 할 수 없으면 묻기 전에 알리고, 지우기 전에 무엇이 지워지는지 보인다 */
class GuestCommandsTest {
    @TempDir File dir;
    final List<String> did = new ArrayList<>();
    private final List<Runnable> later = new ArrayList<>();
    /** 예약한 일이 안 됐다고 사람에게 알린 글 */
    final List<String> told = new ArrayList<>();
    private final Fakes.FakePhone phone = new Fakes.FakePhone();
    private final Commands cs = new Commands();
    boolean installed = true, replaces = true, stoppable, desktop = true, removable = true;
    private String busy, before;
    private GuestRun installing;
    /** 시킨 일의 끝: 시작하지 못한 까닭, 안 된 까닭 (null 이면 됨) */
    Supplier<String> refused, failure;
    boolean wineHolding;
    {
        GuestCommands.add(cs, new GuestCommands.Port() {
            /** 제 끝을 쥔 일 */
            private GuestRun start(String what) {
                did.add(what);
                if (refused != null) return GuestRun.refused(refused);
                return GuestRunsForTest.ended(failure, List.of("앞 줄", "끝 줄"));
            }
            @Override public String status() { return "상태"; }
            @Override public GuestRun startRefresh(Plan agreed) { return start("refresh"); }
            @Override public GuestRun startDesktop(Plan agreed) { return start("desktop"); }
            @Override public GuestRun startReplace(boolean keepHome, Plan agreed) { return start("replace " + keepHome); }
            @Override public GuestRun startDesktopRemove() { return start("remove"); }
            @Override public GuestRun startWineFinish() { return start("wine finish"); }
            @Override public boolean wineLater() { did.add("wine later"); return wineHolding; }
            @Override public String videoDecode() { return "해독 상태"; }
            @Override public void closeDesktop() { did.add("close"); }
            @Override public void reopenDesktop() { did.add("reopen"); }
            @Override public String busy() { return busy; }
            @Override public GuestRun installing() { return installing; }
            @Override public boolean installed() { return installed; }
            @Override public Plan plan(Job j, boolean keepHome) {
                return new Plan(j != Job.BASE || !replaces ? Loss.NONE : keepHome ? Loss.SYSTEM : Loss.HOME, 0);
            }
            @Override public String before() { return before; }
            @Override public boolean inVm() { return false; }
            @Override public boolean stopReplace() { return stoppable; }
            @Override public boolean hasDesktop() { return desktop; }
            @Override public boolean desktopRemovable() { return removable; }
            @Override public String size() { return "용량"; }
            @Override public String step() { return ""; }
        }, new Jobs(dir, later::add, told::add), Fakes.FACTS);
    }

    Reply run(String name, Map<String, ?> args) { return cs.run(new Call(cs.find(name), new JSONObject(args), Commands.phoneIo(phone, t -> { }))); }

    @Test void 다시_설치의_모달은_지워지는_것과_남는_것과_마지막_백업을_보인다() {
        assertTrue(run("ubuntu_replace", Map.of("keep_home", true)).error);
        assertTrue(run("ubuntu_replace", Map.of("keep_home", false)).error);
        String keep = phone.asked.get(0), wipe = phone.asked.get(1);
        for (String s : phone.asked) assertTrue(s.contains("삭제") && s.contains("유지") && s.contains("마지막 백업: 3일 전") && s.contains("모니터에서 연 프로그램"), s);
        assertTrue(keep.contains("유지: 홈") && wipe.contains("홈(파일·ssh 키·프로그램 설정) 포함"), wipe);
        assertTrue(later.isEmpty() && did.isEmpty(), "거절하면 아무것도 하지 않는다");
    }

    @Test void 다른_일이_돌면_허용을_묻지_않고_거절한다() {
        phone.allow = true;
        busy = "Pocketop 백업 내보내기";
        for (String c : List.of("ubuntu_refresh", "ubuntu_desktop_install", "ubuntu_desktop_remove")) {
            Reply r = run(c, Map.of());
            assertTrue(r.error && r.text.contains("Pocketop 백업 내보내기"), c + ": " + r.text);
        }
        assertTrue(run("ubuntu_replace", Map.of("keep_home", true)).error);
        assertEquals(List.of(), phone.asked);
        assertEquals(List.of(), did);
    }

    /** 앱이 열리면 끊긴 설치를 스스로 잇는다: 이어서 친 명령이 '이미 하는 중' 이라고 거절하면 안 된다 */
    @Test void 앱이_잇고_있는_설치에는_붙어서_그_끝을_답한다() {
        busy = "우분투 설치";
        installing = GuestRunsForTest.ended(null, List.of());
        Reply r = run("ubuntu_desktop_install", Map.of());
        assertFalse(r.error, r.text);
        installing = GuestRunsForTest.ended(() -> "망이 끊김", List.of());
        r = run("ubuntu_desktop_install", Map.of());
        assertTrue(r.error && r.text.contains("망이 끊김"), r.text);
        assertEquals(List.of(), phone.asked);
        assertEquals(List.of(), did, "새로 시작하지 않는다");
        assertTrue(run("ubuntu_desktop_remove", Map.of()).error, "다른 일은 그대로 거절한다");
    }

    @Test void 이_폰에서_안_되면_허용을_묻지_않고_거절한다() {
        before = "이 폰에서는 안 됨";
        for (boolean keep : new boolean[] {true, false}) assertEquals("이 폰에서는 안 됨", run("ubuntu_replace", Map.of("keep_home", keep)).text);
        assertEquals("이 폰에서는 안 됨", run("ubuntu_desktop_install", Map.of()).text);
        assertEquals(List.of(), phone.asked);
        assertEquals(List.of(), did);
    }

    /** 앱은 브라우저를 깔지 않는다 (결정 112) */
    @Test void 브라우저를_까는_명령은_없다() {
        assertNull(cs.find("chrome_install"));
    }

    @Test void 데스크탑_지우기는_내리고_지운_뒤_실패해도_다시_놓는다() {
        phone.allow = true;
        failure = () -> "망이 끊김";
        assertFalse(run("ubuntu_desktop_remove", Map.of()).error);
        assertEquals(List.of(), did, "답이 나간 뒤에 한다");
        later.get(0).run();
        assertEquals(List.of("close", "remove", "reopen"), did);
        assertTrue(CommandStatus.lastJob().contains("망이 끊김"), CommandStatus.lastJob());
    }

    @Test void 시킨_일이_안_됐으면_까닭과_그_일의_로그로_끝난다() {
        failure = () -> Texts.get(R.string.fail_no_host);
        for (String c : List.of("ubuntu_refresh", "ubuntu_desktop_install")) {
            Reply r = Texts.inTerminal(() -> run(c, Map.of()));
            assertEquals(Exit.FAILED, r.exit, c);
            assertTrue(r.text.contains(Texts.inTerminal(() -> Texts.get(R.string.fail_no_host))) && r.text.endsWith("앞 줄\n끝 줄"), r.text);
        }
    }

    /** 까닭을 폰의 언어로 굳히면 터미널의 pocketop status 에 한국어가 섞인다 */
    @Test void 예약한_일의_시작하지_못한_까닭도_읽는_쪽의_언어다() {
        phone.allow = true;
        refused = () -> Texts.get(R.string.backup_needs_screen);
        assertFalse(run("ubuntu_replace", Map.of("keep_home", true)).error);
        later.get(0).run();
        String terminal = Texts.inTerminal(CommandStatus::lastJob);
        assertFalse(terminal.matches("(?s).*[가-힣].*"), terminal);
        assertTrue(CommandStatus.lastJob().contains(Texts.get(R.string.backup_needs_screen)), CommandStatus.lastJob());
    }

    @Test void 패키지_목록이_없는_데스크탑은_다시_설치를_알려_준다() {
        removable = false;
        assertTrue(run("ubuntu_desktop_remove", Map.of()).text.contains(Texts.get(R.string.ubuntu_desktop_old)));
        desktop = false;
        assertTrue(run("ubuntu_desktop_remove", Map.of()).text.contains("데스크톱 미설치"));
        assertEquals(List.of(), phone.asked);
    }

    @Test void 갱신은_고르면_데스크탑을_내리고_한다() {
        run("ubuntu_refresh", Map.of());
        assertEquals(List.of("refresh"), did);
        did.clear();
        run("ubuntu_refresh", Map.of("close_desktop", true));
        assertEquals(List.of("close", "refresh", "reopen"), did);
    }

    @Test void 망가진_우분투도_지워지는_것을_보인다() {
        installed = false;
        run("ubuntu_replace", Map.of("keep_home", false));
        assertTrue(phone.asked.get(0).contains("홈(파일·ssh 키·프로그램 설정) 포함"), phone.asked.get(0));
    }

    @Test void 멈추기는_묻지_않고_멈출_수_없으면_까닭을_알린다() {
        assertTrue(run("ubuntu_replace_stop", Map.of()).error);
        stoppable = true;
        assertFalse(run("ubuntu_replace_stop", Map.of()).error);
        assertEquals(List.of(), phone.asked);
    }

    @Test void 우분투가_없으면_설치는_지우는_것이_없다고_보인다() {
        installed = replaces = false;
        run("ubuntu_replace", Map.of("keep_home", true));
        assertTrue(phone.asked.get(0).contains("삭제되는 것 없음"), phone.asked.get(0));
        assertTrue(run("ubuntu_refresh", Map.of()).error);
    }
}
