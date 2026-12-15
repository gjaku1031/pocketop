package io.github.gjaku1031.pocketop.connect;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;

/**
 * 연결 창의 머신 확인 (#349, 자세히 #372): 게스트 ~/.ssh/config 를 읽고, 머신마다 붙여 두는 연결({@link MachineLink})로 로그인까지 해 본 뒤
 * ({@link SshCheck}) 되면 지연(그 연결로 한 줄 왕복)·주소·머신 값을 더 모은다 (ADR-0029 결정 7 의 예외).
 * 확인은 {@link MachineDirectory} 가 뒤에서 미리 해 둔다 (창을 열면 마지막 값을 바로 보인다). 뒷 스레드 전용.
 */
public final class MachineCheck {
    public static final String TAG = "PocketopConnect";
    /** 머신 하나의 로그인 확인 상한 */
    static final long DEADLINE_MS = 9_000;
    /** 정보 모으기 상한 (붙은 연결이라 보통 1초 안) */
    static final long INFO_DEADLINE_MS = 6_000;

    /** 머신 하나를 확인한 결과 */
    public static final class Info {
        public final SshCheck check;
        /** ssh 가 실제로 붙는 주소 (모르면 null) */
        public final String address;
        /** 머신 값 (못 받았거나 Windows 면 null) */
        public final MachineStats stats;
        /** 붙은 연결로 한 줄이 오간 시간 (ms, 모르면 -1) */
        public final long latencyMs;
        /** 확인을 끝낸 때 (벽시계 ms) */
        public final long checkedAt;
        /** Windows 머신 (herdr 가 없어 연결 창에서 붙지 않는다) */
        public final boolean windows;
        Info(SshCheck check, String address, MachineStats stats, long latencyMs, long checkedAt, boolean windows) {
            this.check = check; this.address = address; this.stats = stats; this.latencyMs = latencyMs; this.checkedAt = checkedAt;
            this.windows = windows;
        }
    }

    private MachineCheck() { }

    /** 게스트 ~/.ssh/config 의 머신 이름들 (막히지 않는 파일 하나 읽기). 우분투·파일이 없으면 빈 목록 */
    public static List<String> hosts() {
        if (LinuxRuntime.context() == null || !LinuxRuntime.available()) return Collections.emptyList();
        File f = new File(LinuxRuntime.hostHome(), ".ssh/config");
        if (!f.isFile()) return Collections.emptyList();
        try { return SshHosts.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)); }
        catch (IOException e) {
            Log.w(TAG, "~/.ssh/config 를 읽지 못함", e);
            return Collections.emptyList();
        }
    }

    /**
     * 머신 하나를 확인한다 (막힌다: 길어야 로그인 상한 + 정보 상한). 끝나면 연결을 규칙대로 닫는다 ({@link MachineLink#closeAfterCheck}, #377)
     * @param panelOpen 연결 창이 열려 있다 (그동안은 연결을 남겨 둔다)
     */
    public static Info check(String host, boolean panelOpen) {
        try { return checkOnce(host); }
        finally { MachineLink.afterCheck(host, panelOpen); }
    }

    private static Info checkOnce(String host) {
        MachineLink link = MachineLink.of(host);
        MachineLink.Opened o = link.open(DEADLINE_MS);
        String address = SshHosts.resolvedHost(GuestSsh.config(host));
        if (o.check.state != SshCheck.State.OK) return new Info(o.check, address, null, -1, System.currentTimeMillis(), o.windows);
        long latency = link.ping(INFO_DEADLINE_MS);
        MachineStats s = o.windows ? null : link.probe(MachineProbe.phoneTailscaleIp(), INFO_DEADLINE_MS);
        return new Info(o.check, address, s, latency, System.currentTimeMillis(), o.windows);
    }
}
