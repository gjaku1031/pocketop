package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 개발자 옵션을 따라 pocketop-mcp-link 를 띄우고 내리기 (#210) */
class McpLinkTest {
    private final List<String> did = new ArrayList<>();
    private long now = 1_000_000;
    private boolean ready = true, offOk = true, startFails;
    private final List<boolean[]> runs = new ArrayList<>();   // 띄운 것마다 [살았나]

    private final McpLink link = new McpLink(new McpLink.Port() {
        @Override public boolean ready() { return ready; }
        @Override public McpLink.Running start() throws IOException {
            if (startFails) throw new IOException("못 띄움");
            did.add("start");
            boolean[] alive = {true};
            runs.add(alive);
            return new McpLink.Running() {
                @Override public boolean alive() { return alive[0]; }
                @Override public void stop() { alive[0] = false; did.add("stop"); }
            };
        }
        @Override public boolean off() { did.add("off"); return offOk; }
        @Override public long now() { return now; }
    });

    private void die() { runs.get(runs.size() - 1)[0] = false; }

    @Test void 꺼진_채_뜨면_한_번_치운다() {
        link.step();
        link.step();
        assertEquals(List.of("off"), did, "앞 프로세스가 빼지 못한 것");
    }

    @Test void 켜면_띄우고_끄면_내리고_치운다() {
        link.set(true);
        link.step();
        link.step();
        assertEquals(List.of("start"), did);
        link.set(false);
        link.step();
        link.step();
        assertEquals(List.of("start", "stop", "off"), did);
        link.set(true);
        link.step();
        link.set(false);
        link.step();
        assertEquals(List.of("start", "stop", "off", "start", "stop", "off"), did, "다시 끄면 다시 치운다");
    }

    @Test void 치우기를_마치지_못하면_나중에_다시() {
        offOk = false;
        assertEquals(McpLink.OFF_AGAIN_MS, link.step());
        offOk = true;
        link.step();
        link.step();
        assertEquals(List.of("off", "off"), did);
    }

    @Test void 우분투를_아직_못_쓰면_기다린다() {
        ready = false;
        link.set(true);
        assertEquals(McpLink.NOT_READY_MS, link.step());
        assertEquals(List.of(), did);
        ready = true;
        link.step();
        assertEquals(List.of("start"), did);
    }

    @Test void 죽으면_늘려_가며_다시_띄운다() {
        link.set(true);
        link.step();
        die();
        assertEquals(McpLink.FIRST_MS, link.step(), "처음은 1초 뒤");
        now += McpLink.FIRST_MS;
        link.step();
        die();
        now += 10;
        assertEquals(2 * McpLink.FIRST_MS, link.step(), "잇달아 죽으면 두 배");
        now += 2 * McpLink.FIRST_MS;
        link.step();
        now += McpLink.STEADY_MS;
        die();
        assertEquals(McpLink.FIRST_MS, link.step(), "오래 돌았으면 처음부터");
        assertEquals(3, runs.size());
    }

    @Test void 못_띄워도_늘려_가며() {
        startFails = true;
        link.set(true);
        assertEquals(McpLink.FIRST_MS, link.step());
        now += McpLink.FIRST_MS;
        assertEquals(2 * McpLink.FIRST_MS, link.step());
        for (int i = 0; i < 20; i++) { now += McpLink.MAX_MS; link.step(); }
        now += McpLink.MAX_MS;
        assertEquals(McpLink.MAX_MS, link.step(), "상한");
    }
}
