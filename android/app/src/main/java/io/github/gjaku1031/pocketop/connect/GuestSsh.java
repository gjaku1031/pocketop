package io.github.gjaku1031.pocketop.connect;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 게스트 ssh 의 공통 인자 (#349·#372): 사용자의 게스트 ~/.ssh/config·키 그대로, 아무것도 묻지 않고(BatchMode) TCP 연결 상한을 둔다.
 * 머신에 오래 붙는 연결은 {@link MachineLink}. ControlMaster(다중화)는 쓰지 않는다: 폰 앱 샌드박스가 link() 를 막는다 (12-05 실기).
 */
public final class GuestSsh {
    static final String TAG = MachineCheck.TAG;
    /** TCP 연결 상한 (초) */
    static final int CONNECT_TIMEOUT_S = 5;

    private GuestSsh() { }

    /** 게스트에서 띄울 ssh 명령줄 */
    static String[] args(String host, String... remote) {
        List<String> a = new ArrayList<>(Arrays.asList("/usr/bin/ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=" + CONNECT_TIMEOUT_S,
                "-o", "ServerAliveInterval=15", "-o", "ServerAliveCountMax=2", "-o", "LogLevel=ERROR", host));
        a.addAll(Arrays.asList(remote));
        return a.toArray(new String[0]);
    }

    /** {@code ssh -G <머신>} 의 출력: 머신에 붙지 않고 설정만 푼다 (주소 보이기). 못 하면 빈 글 */
    public static String config(String host) {
        Process p;
        try {
            p = LinuxRuntime.process("/usr/bin/ssh", "-G", host).redirectInput(new File("/dev/null")).redirectErrorStream(true).start();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, host + ": ssh -G 를 띄우지 못함", e);
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = p.getInputStream()) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0 && out.size() < 64 * 1024) out.write(b, 0, n);
            if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (IOException e) {
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
