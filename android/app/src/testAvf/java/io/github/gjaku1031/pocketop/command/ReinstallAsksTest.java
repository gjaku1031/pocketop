package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.AvfSetup;
import io.github.gjaku1031.pocketop.guest.GuestRun;
import io.github.gjaku1031.pocketop.guest.SetupForTest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Job;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup.Plan;
import io.github.gjaku1031.pocketop.vm.DisksForTest;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmInstall;
import io.github.gjaku1031.pocketop.vm.VmPort;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * avf 판에서 홈이 지워질 때는 허용 창과 답이 반드시 그렇게 말하는지. 명령, 설치 일꾼, 디스크는 진짜이고 가상 머신만 가짜다.
 * 다시 깔기를 모든 자리에서 끊은 뒤 할 수 있는 것을 모두 해 보고, {@code home.img} 가 실제로 갈렸는지와 견준다.
 */
class ReinstallAsksTest {
    private static final String HOME_LOST = "홈(파일·ssh 키·프로그램 설정) 포함";
    /** 끊는 자리의 수: 권한, 끄기, 디스크를 바꾸는 걸음 셋, 바꾼 뒤, 까는 도중. 그 다음 것은 끊지 않는다 */
    private static final int CUTS = 7;

    @TempDir File root;
    private int dirs;

    /** 앱이 그 자리에서 죽었다 */
    private static final class Killed extends Error { }

    /** 폰 한 대. 앱을 다시 띄워도 디스크는 남는다 */
    private final class Device {
        final File dir = new File(root, "" + dirs++);
        final VmDisks disks = DisksForTest.small(dir);
        final SetupForTest parts = new SetupForTest();
        Fakes.FakePhone phone;
        AvfSetup setup;
        private Commands commands;
        /** 예약한 일 */
        private final List<Runnable> later = new ArrayList<>();
        private int cutAt = -1;
        private boolean kill;

        Device() throws IOException {
            assertTrue(dir.mkdirs());
            fill(disks.system());
            fill(disks.home());
            open();
        }

        private void fill(File disk) throws IOException {
            byte[] b = new byte[8192];
            Arrays.fill(b, (byte) 7);
            Files.write(disk.toPath(), b);
        }

        /** 사람의 파일이 든 홈이 그대로 있다 */
        boolean homeKept() throws IOException { return disks.home().length() == 8192 && Files.readAllBytes(disks.home().toPath())[0] == 7; }

        private void at(int place) throws IOException {
            if (place != cutAt) return;
            if (kill) throw new Killed();
            throw new IOException("끊김");
        }

        /** 앱을 띄운다 */
        void open() {
            later.clear();
            phone = new Fakes.FakePhone();
            phone.allow = true;
            setup = parts.make(disks, new VmPort() {
                @Override public String status() { throw new AssertionError(); }
                @Override public String start(int memMb, Consumer<String> progress) { throw new AssertionError(); }
                @Override public String stop(boolean force, Consumer<String> progress) { throw new AssertionError(); }
                @Override public Closeable hold() { throw new AssertionError(); }
                @Override public String swap(String choice) { throw new AssertionError(); }
                @Override public List<String> log(boolean previous, int lines) { throw new AssertionError(); }
                @Override public String powerOff() throws IOException { at(1); return "OFF"; }

                @Override public void install(VmDisks.Fresh fresh, VmInstall.Watch w) throws IOException {
                    int[] step = {2};
                    try {
                        DisksForTest.renew(disks, fresh, () -> {
                            try { at(step[0]++); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                        });
                    } catch (java.io.UncheckedIOException e) { throw e.getCause(); }
                    at(5);
                    at(6);
                }
            }, new AvfSetup.Grants() {
                @Override public boolean missing() { return true; }
                @Override public boolean reachable() { return true; }
                @Override public void get() throws IOException { at(0); }
            }, Runnable::run);
            commands = new Commands();
            GuestCommands.add(commands, new Port(setup), new Jobs(dir, later::add, t -> { }), Fakes.FACTS);
        }

        Reply run(String name, Map<String, ?> args) {
            Reply r = commands.run(new Call(commands.find(name), new JSONObject(args), Commands.phoneIo(phone, t -> { })));
            while (!later.isEmpty()) later.remove(0).run();
            return r;
        }
    }

    /** 설치 일꾼을 명령에 잇는다 ({@code PocketopCommands} 의 것과 같은 꼴) */
    private record Port(AvfSetup setup) implements GuestCommands.Port {
        @Override public String status() { return ""; }
        @Override public GuestRun startRefresh(Plan p) { return setup.begin(Job.REFRESH, false, p); }
        @Override public GuestRun startDesktop(Plan p) { return setup.begin(Job.DESKTOP, false, p); }
        @Override public GuestRun startDesktopRemove() { throw new AssertionError(); }
        @Override public GuestRun startWineFinish() { throw new AssertionError(); }
        @Override public boolean wineLater() { throw new AssertionError(); }
        @Override public void closeDesktop() { }
        @Override public void reopenDesktop() { }
        @Override public String videoDecode() { return ""; }
        @Override public String busy() { return setup.running() ? "설치" : null; }
        @Override public boolean installed() { return true; }
        @Override public Plan plan(Job j, boolean keepHome) { return setup.plan(j, keepHome); }
        @Override public String before() { return setup.before() == null ? null : setup.before().text(); }
        @Override public boolean inVm() { return setup.inVm(); }
        @Override public boolean hasDesktop() { return true; }
        @Override public boolean desktopRemovable() { return false; }
        @Override public String size() { return ""; }
        @Override public String step() { return ""; }
        @Override public GuestRun startReplace(boolean keepHome, Plan p) { return setup.begin(Job.BASE, keepHome, p); }
        @Override public boolean stopReplace() { return false; }
    }

    /** 하나를 고르고, 홈이 갈렸으면 창과 답이 그렇게 말했는지 본다 */
    private static void choose(Device d, String what, String where) throws IOException {
        d.phone.asked.clear();
        Reply r = switch (what) {
            case "홈만 남기기" -> d.run("ubuntu_replace", Map.of("keep_home", true));
            case "전부 지우기" -> d.run("ubuntu_replace", Map.of("keep_home", false));
            case "이어서" -> d.run("ubuntu_desktop_install", Map.of());
            case "갱신" -> d.run("ubuntu_refresh", Map.of());
            default -> throw new AssertionError(what);
        };
        boolean says = d.phone.asked.toString().contains(HOME_LOST);
        if (!d.homeKept()) {
            assertTrue(says, "홈을 지우면서 말하지 않는다: " + where + " / " + d.phone.asked);
            assertTrue(r.text.contains(HOME_LOST), "답이 말하지 않는다: " + where + " / " + r.text);
        }
        assertEquals(what.equals("전부 지우기"), says, where + " / " + d.phone.asked);
    }

    @Test void 어디서_끊겼다_무엇을_골라도_홈이_지워질_때는_그렇게_말한다() throws Exception {
        int wiped = 0;
        for (String first : List.of("홈만 남기기", "전부 지우기")) for (int cut = 0; cut <= CUTS; cut++) for (boolean kill : new boolean[] {false, true})
            for (boolean resumes : new boolean[] {false, true}) for (String second : List.of("홈만 남기기", "전부 지우기", "이어서", "갱신")) {
                String where = first + " → " + cut + (kill ? " 죽음" : " 안 됨") + (resumes ? " → 앱이 뜸" : "") + " → " + second;
                Device d = new Device();
                d.cutAt = cut;
                d.kill = kill;
                try {
                    choose(d, first, where);
                    assertFalse(kill && cut < CUTS, "끊는 자리를 지나지 않았다: " + where);
                } catch (Killed e) {
                    assertTrue(d.homeKept() || d.phone.asked.toString().contains(HOME_LOST), where);
                }
                d.cutAt = -1;
                d.fill(d.disks.home());   // 그 사이 사람이 쓴 것
                d.open();
                if (resumes) {
                    d.setup.resume();
                    assertTrue(d.homeKept(), "묻지 않고 잇다가 홈을 지운다: " + where);
                }
                choose(d, second, where);
                if (!d.homeKept()) wiped++;
            }
        assertEquals(2 * (CUTS + 1) * 2 * 2, wiped, "전부 지우기를 고른 만큼만 지워진다");
    }

    @Test void 허락을_기다리는_동안_지워질_것이_바뀌면_하지_않는다() throws Exception {
        Device d = new Device();
        Files.delete(d.disks.home().toPath());
        d.phone.whileApproving = () -> {
            try { d.fill(d.disks.home()); } catch (IOException e) { throw new AssertionError(e); }
        };
        Reply r = d.run("ubuntu_replace", Map.of("keep_home", false));
        assertTrue(r.error && d.homeKept() && d.disks.installed(), r.text);
        assertFalse(d.phone.asked.get(0).contains(HOME_LOST));
        d.run("ubuntu_replace", Map.of("keep_home", false));
        assertTrue(d.phone.asked.get(1).contains(HOME_LOST) && !d.homeKept());
    }

    @Test void 이어서_설치도_모바일_데이터를_묻는다() throws Exception {
        Device d = new Device();
        d.disks.write(new VmDisks.Setup(false, 0, true, false, false));
        d.parts.metered = true;
        d.phone.allow = false;
        assertTrue(d.run("ubuntu_desktop_install", Map.of()).error);
        assertTrue(d.phone.asked.get(0).contains("모바일 데이터") && d.phone.asked.get(0).contains("700MB"), d.phone.asked.get(0));
        assertTrue(d.disks.setup().paused(), "거절하면 시작하지 않는다");
        d.phone.allow = true;
        assertFalse(d.run("ubuntu_desktop_install", Map.of()).error);
        assertTrue(d.disks.installed());

        d.disks.write(new VmDisks.Setup(false, 0, true, false, false));
        d.parts.metered = false;
        d.phone.asked.clear();
        assertFalse(d.run("ubuntu_desktop_install", Map.of()).error);
        assertEquals(List.of(), d.phone.asked, "와이파이면 묻지 않는다");
    }

    @Test void 끄지_못했다고_말한_뒤에_켜려_해도_홈을_지우지_않는다() throws Exception {
        Device d = new Device();
        d.cutAt = 1;
        d.kill = true;
        try {
            d.run("ubuntu_replace", Map.of("keep_home", false));
        } catch (Killed e) { assertTrue(d.homeKept()); }
        d.kill = false;   // 이제 끄지 못한다고 답한다
        d.open();
        assertTrue(d.setup.resume().contains("끌 수 없습니다"));
        assertThrows(IOException.class, () -> DisksForTest.renew(d.disks, null, () -> { }));
        assertTrue(d.homeKept());
    }
}
