package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 문라이트 기록에 PC 이름과 주소가 남지 않는다 (#65) */
class StreamNamesTest {
    private static final String HOME = "192.168." + "0.10", TUNNEL = "100." + "101.102.103";
    private final StreamNames names = new StreamNames();

    private static StreamPc pc(String name, String uuid) {
        return new StreamPc(HOME, 47989, 47984, name, uuid, new byte[]{1}).withAlt("game.example.com").withAlt(TUNNEL);
    }

    @Test
    void 아는_PC_의_이름과_주소를_가린다() {
        StreamPc pc = pc("거실데스크탑", "u1");
        names.learn(pc);
        String s = names.clean("연결 시작: " + pc + " 다음은 Game.Example.com, 거실데스크탑에 붙음");
        assertFalse(s.contains("거실") || s.contains(HOME) || s.toLowerCase().contains("game.example"), s);
        assertTrue(s.matches("연결 시작: PC-[0-9a-f]{4} \\(<집 주소>\\) 다음은 <다른 주소>, PC-[0-9a-f]{4}에 붙음"), s);
    }

    @Test
    void PC_마다_꼬리표가_다르다() {
        names.learn(pc("alpha", "u1"));
        names.learn(pc("beta", "u2"));
        assertNotEquals(names.clean("alpha"), names.clean("beta"));
        assertEquals("alphabet", names.clean("alphabet"), "낱말의 일부는 이름이 아니다");
    }

    @Test
    void PC_의_앱_이름을_가린다() {
        for (String app : new String[]{"Desktop", "Steam Big Picture", "지어낸 게임", "X"}) names.learnApp(app);
        assertEquals("앱=<PC 앱> 없음: Desktop, Steam Big Picture, <PC 앱>, X", names.clean("앱=지어낸 게임 없음: Desktop, Steam Big Picture, 지어낸 게임, X"));
    }

    @Test
    void 모르는_주소도_모양으로_가린다() {
        assertEquals("failed to connect to /<주소> (port 47989) from /<주소>",
                names.clean("failed to connect to /" + TUNNEL + " (port 47989) from /" + HOME));
        assertEquals("[<주소>]:47989 과 <주소>", names.clean("[2001:db8::1]:47989 과 2001:db8::2%wlan0"));
        assertEquals("<주소>:47989", names.clean(HOME + ":47989"));
    }

    @Test
    void 통계와_시각은_그대로다() {
        String stats = "stats 2560x1440 119.9fps 손실=0.00% 망=3.21M/s rtt=5ms(편차 1) PC처리=5.1/8.2/6.6ms | 12:34:56.789 | 자체 페이서 1199장 (박자 8.3390 ms)";
        names.learn(pc("PC", "u1"));
        assertEquals(stats + " 스트림 PC", names.clean(stats + " 스트림 PC"));
    }
}
