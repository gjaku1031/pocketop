package io.github.gjaku1031.pocketop.connect;

import android.util.Log;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;

/**
 * 머신을 한 번 들여다본다 (#372): 그 머신에 붙여 둔 {@link MachineLink} 로 probe 함수(guest/assets/linux/pocketop-machine-probe)를 부른다.
 * 폰의 Tailscale IP 를 넘겨 머신 쪽 {@code tailscale status} 에서 폰까지의 길(직결·릴레이)을 찾게 한다. 뒷 스레드 전용.
 */
public final class MachineProbe {
    private MachineProbe() { }

    /** 머신 값. 못 붙었거나 Windows 이거나 답이 없으면 null (까닭은 MachineLink 가 바뀔 때만 로그에) */
    public static MachineStats run(String host, long deadlineMs) {
        return MachineLink.of(host).probe(phoneTailscaleIp(), deadlineMs);
    }

    /** 폰의 Tailscale 주소 (100.64.0.0/10, Tailscale 앱의 VPN). 없으면 null */
    static String phoneTailscaleIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    String ip = a.getHostAddress();
                    if (MachineStats.isTailscaleIp(ip)) return ip;
                }
            }
        } catch (SocketException | RuntimeException e) {
            Log.w(GuestSsh.TAG, "폰 망 주소를 읽지 못함", e);
        }
        return null;
    }
}
