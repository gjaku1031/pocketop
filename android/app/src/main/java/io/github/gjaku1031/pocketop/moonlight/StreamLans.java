package io.github.gjaku1031.pocketop.moonlight;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * 스트림이 갈 망 고르기 (#64·#84). 안드로이드 없이 판단만 한다: 망 정보는 {@link AndroidLans} 가 모아 주고,
 * 시험은 주소 표로 준다. 망은 무엇이든 된다(안드로이드에서는 {@code Network}).
 */
final class StreamLans<N> {
    interface Port<N> {
        /** 붙어 있는 와이파이·유선 망. VPN 은 뺀다 (VPN 망은 밑에 깔린 와이파이의 표시도 함께 단다) */
        List<N> lans();
        /** 이 앱의 활성 망. 모르면 null */
        N active();
        /** 그 망에서 게이트웨이 없이 바로 닿는 주소 묶음 */
        List<StreamRoute.Prefix> onLink(N n);
        /** PC 주소(숫자 주소나 이름)를 풀어 낸다. 못 풀면 빈 목록 (일꾼 스레드) */
        List<InetAddress> resolve(String address);
    }

    private final Port<N> port;

    StreamLans(Port<N> port) { this.port = port; }

    /**
     * 와이파이(와 유선 랜)에서 게이트웨이 없이 바로 닿는 주소 묶음. VPN 망은 뺀다: tailnet 은 "바로 닿는" 길로 보여도 터널이다.
     * 활성 망만 보지 않고 모든 망을 본다: 활성 망이 VPN(exit node)이어도 와이파이는 그 아래에 붙어 있다
     */
    List<StreamRoute.Prefix> onLink() {
        List<StreamRoute.Prefix> out = new ArrayList<>();
        for (N n : port.lans()) out.addAll(port.onLink(n));
        return out;
    }

    /**
     * 같은 망인지 먼 길인지는 PC 주소로 정한다 ({@link StreamRoute}). 상류의 자동 판단은 활성 망이 VPN 이면 늘 원격이다.
     * @param wifiMissed 같은 망으로 보이는 주소인데 와이파이로는 PC 가 없었다 (카페 와이파이와 회사 망의 대역이 같은 때): VPN 너머다
     */
    StreamRoute route(String address, boolean wifiMissed) {
        return StreamRoute.decide(port.resolve(address), wifiMissed ? List.of() : onLink());
    }

    /** 이 앱의 활성 망이 아닌 와이파이·유선 망 (#64). 활성 망이 와이파이 자신이면 소켓을 묶어도 달라지는 것이 없어 뺀다 */
    List<N> aside() {
        List<N> out = new ArrayList<>(port.lans());
        if (!out.isEmpty()) out.remove(port.active());
        return out;
    }

    /** 그 주소로 갈 때 묶을 망: 게이트웨이 없이 바로 닿는 망, 없으면 처음 것 (공유기 너머의 다른 사설 대역) */
    N lanFor(StreamPc.Endpoint e, List<N> lans) {
        for (N n : lans)
            if (StreamRoute.decide(port.resolve(e.address), port.onLink(n)).local) return n;
        return lans.get(0);
    }
}
