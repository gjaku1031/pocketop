package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 우분투 명령 (#17): 할 수 없으면 묻기 전에 알리고, 지우기 전에 무엇이 지워지는지 보인다 */
class GuestCommandsTest {
    @TempDir File dir;
    private final List<String> did = new ArrayList<>();
    private final List<Runnable> later = new ArrayList<>();
    /** 예약한 일이 안 됐다고 사람에게 알린 글 */
    final List<String> told = new ArrayList<>();
    private final Fakes.FakePhone phone = new Fakes.FakePhone();
    private final Commands cs = new Commands();
    private boolean installed = true, replaces = true, stoppable, desktop = true, removable = true, wine;
    private String busy, error, wineFinishWhy;
    private boolean wineHolding;
    {
        GuestCommands.add(cs, new GuestCommands.Port() {
            private boolean start(String what) { did.add(what); return true; }
            @Override public String status() { return "상태"; }
            @Override public boolean startRefresh() { return start("refresh"); }
            @Override public boolean startDesktop() { return start("desktop"); }
            @Override public String startReplace(boolean keepHome) { start("replace " + keepHome); return null; }
            @Override public boolean startDesktopRemove() { return start("remove"); }
            @Override public boolean startWine() { return start("wine on"); }
            @Override public boolean startWineRemove() { return start("wine off"); }
            @Override public String startWineFinish() { start("wine finish"); return wineFinishWhy; }
            @Override public boolean wineLater() { did.add("wine later"); return wineHolding; }
            @Override public boolean hasWine() { return wine; }
            @Override public void closeDesktop() { did.add("close"); }
            @Override public void reopenDesktop() { did.add("reopen"); }
            @Override public String busy() { return busy; }
            @Override public boolean installed() { return installed; }
            @Override public boolean replaces() { return replaces; }
            @Override public boolean stopReplace() { return stoppable; }
            @Override public boolean hasDesktop() { return desktop; }
            @Override public boolean desktopRemovable() { return removable; }
            @Override public String size() { return "용량"; }
            @Override public boolean running() { return false; }
            @Override public String step() { return ""; }
            @Override public String error() { return error; }
            @Override public String logTail(int max) { return "꼬리"; }
        }, new Jobs(dir, later::add, told::add), Fakes.FACTS);
    }

    private Reply run(String name, Map<String, ?> args) { return cs.run(new Call(cs.find(name), new JSONObject(args), Commands.phoneIo(phone, t -> { }))); }

    @Test void 다시_설치의_모달은_지워지는_것과_남는_것과_마지막_백업을_보인다() {
        assertTrue(run("ubuntu_replace", Map.of("keep_home", true)).error);
        assertTrue(run("ubuntu_replace", Map.of("keep_home", false)).error);
        String keep = phone.asked.get(0), wipe = phone.asked.get(1);
        for (String s : phone.asked) assertTrue(s.contains("삭제") && s.contains("유지") && s.contains("마지막 백업: 3일 전") && s.contains("모니터에서 연 프로그램"), s);
        assertTrue(keep.contains("유지: 홈") && wipe.contains("홈(파일·ssh 키·Claude 설정) 포함"), wipe);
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

    @Test void Chrome_설치는_확장이_맡아_명령이_없다() {
        assertNull(cs.find("chrome_install"));
    }

    @Test void 데스크탑_지우기는_내리고_지운_뒤_실패해도_다시_놓는다() {
        phone.allow = true;
        error = "망이 끊김";
        assertFalse(run("ubuntu_desktop_remove", Map.of()).error);
        assertEquals(List.of(), did, "답이 나간 뒤에 한다");
        later.get(0).run();
        assertEquals(List.of("close", "remove", "reopen"), did);
        assertTrue(CommandStatus.lastJob().contains("망이 끊김"), CommandStatus.lastJob());
    }

    /** 설정 › 우분투의 Wine 스위치가 부르는 명령 (결정 107) */
    @Test void Wine_켜기는_데스크탑이_있어야_끄기는_켜져_있어야_한다() {
        phone.allow = true;
        desktop = false;
        assertTrue(run("ubuntu_wine_on", Map.of()).text.contains("데스크톱 미설치"));
        desktop = true;
        assertFalse(run("ubuntu_wine_on", Map.of()).error);
        assertEquals(List.of("wine on"), did);
        did.clear();
        assertTrue(run("ubuntu_wine_off", Map.of()).text.contains("Wine 꺼짐"));
        assertEquals(List.of(), did);
        wine = true;
        assertFalse(run("ubuntu_wine_off", Map.of()).error);
        assertTrue(phone.asked.get(0).contains("유지: 설치한 Windows 프로그램과 그 데이터"), phone.asked.get(0));
        assertEquals(List.of("wine off"), did);
    }

    /** 상시 알림의 '다시 시도' 와 같은 일: 시작하지 못하면 까닭을 그대로 */
    @Test void Windows_프로그램_다시_준비는_못_한_까닭을_알린다() {
        wineFinishWhy = "네트워크 없음";
        Reply r = run("ubuntu_wine_finish", Map.of());
        assertTrue(r.error);
        assertTrue(r.text.contains("네트워크 없음"), r.text);
        wineFinishWhy = null;
        assertFalse(run("ubuntu_wine_finish", Map.of()).error);
        assertEquals(List.of("wine finish", "wine finish"), did);
        installed = false;
        assertTrue(run("ubuntu_wine_finish", Map.of()).error, "우분투가 없으면 부르지 않는다");
        assertEquals(2, did.size());
    }

    /** 상시 알림의 '나중에' 와 같은 일 */
    @Test void 나중에는_붙잡은_데스크톱이_있을_때만_된다() {
        assertTrue(run("ubuntu_wine_later", Map.of()).error);
        wineHolding = true;
        assertFalse(run("ubuntu_wine_later", Map.of()).error);
        assertEquals(List.of("wine later", "wine later"), did);
    }

    @Test void 패키지_목록이_없는_데스크탑은_다시_설치를_알려_준다() {
        removable = false;
        assertTrue(run("ubuntu_desktop_remove", Map.of()).text.contains("홈을 유지하고 우분투를 다시 설치"));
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
        assertTrue(phone.asked.get(0).contains("홈(파일·ssh 키·Claude 설정) 포함"), phone.asked.get(0));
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
