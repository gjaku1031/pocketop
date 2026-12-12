package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.net.InetAddress;
import java.util.List;

/**
 * 스트림 PC 까지의 길이 같은 망인지 먼 길인지와, 그에 맞는 패킷 크기 (#84).
 * 상류 NvConnection 은 "활성 망이 VPN 이면 원격" 으로 본다. 폰에 VPN(예: Tailscale exit node)을 켜 두면 활성 망이 VPN 이 되어,
 * 집 와이파이의 PC 도 늘 원격(작은 패킷)으로 붙었다. 그래서 활성 망이 아니라 PC 주소를 보고 정한다.
 * 어느 VPN 인지는 가리지 않는다 (#229): 와이파이에서 바로 닿지 않으면 모두 원격이다. 안드로이드 없이 판단만 한다 (망 정보는 {@link AndroidStreamEngine} 이 모아 준다).
 */
@NotShown("로그에만 나가는 글")
final class StreamRoute {
    /** 같은 망: 이더넷 MTU 에 맞춘 상류의 큰 패킷 (Game.java 의 setMaxPacketSize) */
    static final int LOCAL_PACKET = 1392;
    /** 먼 길: 터널 안에서 쪼개지지 않게 상류가 원격에 쓰는 크기 */
    static final int REMOTE_PACKET = 1024;

    /** 같은 망(LOCAL)이면 true, 아니면 원격(REMOTE) */
    final boolean local;
    final int packetSize;
    /** 왜 그렇게 정했는지 (로그용) */
    final String why;

    private StreamRoute(boolean local, String why) {
        this.local = local;
        this.packetSize = local ? LOCAL_PACKET : REMOTE_PACKET;
        this.why = why;
    }

    /** 주소 묶음 하나 (예: 192.168.0.0/24) */
    static final class Prefix {
        final byte[] address;
        final int length;

        Prefix(byte[] address, int length) {
            this.address = address.clone();
            this.length = length;
        }

        boolean contains(InetAddress a) {
            byte[] b = a.getAddress();
            if (b.length != address.length || length < 0 || length > b.length * 8) return false;
            for (int bit = 0; bit < length; bit++) {
                int mask = 0x80 >> (bit % 8);
                if ((b[bit / 8] & mask) != (address[bit / 8] & mask)) return false;
            }
            return true;
        }
    }

    /**
     * @param pc     스트림 PC 의 주소 (이름이면 풀어 낸 주소들. 못 풀었으면 빈 목록)
     * @param onLink 와이파이(·유선)에서 게이트웨이 없이 바로 닿는 주소 묶음
     */
    static StreamRoute decide(List<InetAddress> pc, List<Prefix> onLink) {
        for (InetAddress a : pc)
            for (Prefix p : onLink)
                if (p.contains(a)) return new StreamRoute(true, a.getHostAddress() + " 는 와이파이와 같은 망");
        if (pc.isEmpty()) return new StreamRoute(false, "PC 주소를 풀지 못함");
        return new StreamRoute(false, pc.get(0).getHostAddress() + " 는 와이파이 밖 (라우터나 VPN 너머)");
    }

    @Override public String toString() {
        return (local ? "LOCAL" : "REMOTE") + " 패킷 " + packetSize + " (" + why + ")";
    }
}
