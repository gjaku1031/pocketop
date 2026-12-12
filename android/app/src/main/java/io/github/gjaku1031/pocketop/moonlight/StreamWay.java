package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;

/**
 * 스트림 PC 로 가는 길 하나: 어느 주소로, 와이파이에 묶어서 갈지 (#64).
 * 폰에 VPN 앱이 켜져 있으면 같은 집의 PC 로 가는 패킷도 VPN 앱을 한 번 지나며 끊긴다. 그래서 사설 주소는 와이파이(·유선)에 묶은 길을
 * 먼저 두드린다. 사설 주소라도 VPN 너머(회사 망)일 수 있어 같은 주소의 원래 길이 바로 뒤에 선다.
 * 안드로이드 없이 차례만 정한다 (두드리고 붙는 일은 {@link AndroidStreamEngine}).
 */
final class StreamWay {
    final StreamPc.Endpoint to;
    /** 와이파이·유선 망에 묶는다. 아니면 안드로이드가 고르는 길 (VPN 이 켜져 있으면 VPN) */
    final boolean direct;

    private StreamWay(StreamPc.Endpoint to, boolean direct) { this.to = to; this.direct = direct; }

    /**
     * @param routes PC 의 주소들, 가까운 것부터 ({@link StreamPc#routes})
     * @param aside  앱이 쓰는 망이 아닌 와이파이·유선이 따로 있다 (VPN 이 켜져 있거나 셀룰러가 활성 망). 아니면 묶어도 같은 길이라
     *               묶은 길을 두지 않는다
     */
    static List<StreamWay> of(List<StreamPc.Endpoint> routes, boolean aside) {
        List<StreamWay> out = new ArrayList<>();
        for (StreamPc.Endpoint e : routes) {
            if (aside && e.near()) out.add(new StreamWay(e, true));
            out.add(new StreamWay(e, false));
        }
        return out;
    }

    @NotShown("로그에만 나가는 글")
    @Override public String toString() { return direct ? "와이파이에 묶음" : "원래 길"; }
}
