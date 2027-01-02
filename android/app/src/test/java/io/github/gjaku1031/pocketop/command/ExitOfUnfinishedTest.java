package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 기준 화면과 업데이트 명령은 시킨 일이 되지 않았으면 0 이 아닌 끝을 낸다 (ADR-0070) */
class ExitOfUnfinishedTest {
    @TempDir Path dir;
    private boolean applied, paired;
    private String checkFailed, phase = "ready";
    private final List<String> did = new ArrayList<>(), told = new ArrayList<>();

    private final PacesetterCommands.Port pace = new PacesetterCommands.Port() {
        @Override public String status() { return "기준 화면: 상태"; }
        @Override public void apply() { did.add("apply"); }
        @Override public boolean busy() { return false; }
        @Override public boolean applied() { return applied; }
        @Override public boolean paired() { return paired; }
        @Override public String startPairing() { did.add("pair"); return null; }
        @Override public boolean remindWireless() { return true; }
    };

    /** 도는 긴 일의 이름, 없으면 null */
    private String work;

    private final UpdateCommands.Port update = new UpdateCommands.Port() {
        @Override public String status() { return "업데이트 상태"; }
        @Override public String check() { return checkFailed; }
        @Override public String phase() { return phase; }
        @Override public int percent() { return 0; }
        @Override public int newVersion() { return 42; }
        @Override public boolean strands() { return false; }
        @Override public void download() { }
        @Override public String longWork() { return work; }
        @Override public void install() { phase = "ready"; }
        @Override public void askInstall(int version) { did.add("ask"); }
        @Override public void installOver() { did.add("over"); }
    };


    private Reply run(String... argv) {
        Commands cs = new Commands(c -> {
            PacesetterCommands.add(c, pace);
            UpdateCommands.add(c, update, new Jobs(dir.toFile(), Runnable::run, told::add));
        }, new Gate(from -> true));
        return new Exchange(cs, new Fakes.FakePhone(), Entrance.GUEST).run(List.of(argv), t -> { }).reply();
    }

    @Test void 다시_걸기는_걸렸을_때만_됨이다() {
        Reply no = run("pacesetter", "apply");
        assertEquals(Exit.FAILED, no.exit);
        assertEquals("기준 화면: 상태", no.text, "까닭은 상태 글이다");
        applied = true;
        assertEquals(Exit.OK, run("pacesetter", "apply").exit);
        assertEquals(List.of("apply", "apply"), did);
    }

    @Test void 페어링은_뒤이은_걸기가_안_됐어도_페어링이_됐으면_됨이다() {
        assertEquals(Exit.FAILED, run("pacesetter", "pair").exit);
        paired = true;
        assertEquals(Exit.OK, run("pacesetter", "pair").exit);
    }

    @Test void 확인하지_못했으면_까닭과_함께_안_됨이다() {
        assertEquals("업데이트 상태", run("update", "check").text);
        checkFailed = "네트워크 없음";
        Reply no = run("update", "check");
        assertEquals(Exit.FAILED, no.exit);
        assertEquals("네트워크 없음", no.text);
    }

    @Test void 긴_일이_끝나기를_기다려야_하면_안_됨이다() {
        work = "우분투 다시 설치";
        Reply no = run("update", "install");
        assertEquals(Exit.FAILED, no.exit);
        assertTrue(no.text.contains("우분투 다시 설치"), no.text);
        assertEquals(List.of(), did, "설치를 시작하지 않는다");
    }

    @Test void 설치를_그만뒀으면_마지막_일이_실패로_남는다() {
        assertEquals(Exit.OK, run("update", "install").exit, "예약은 됐다");
        assertEquals(List.of("ask", "over"), did);
        assertEquals(1, told.size(), "폰에도 알린다");
        assertTrue(CommandStatus.lastJob().contains("실패"), CommandStatus.lastJob());
    }
}
