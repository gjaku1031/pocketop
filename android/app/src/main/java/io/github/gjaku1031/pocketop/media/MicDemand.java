package io.github.gjaku1031.pocketop.media;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 게스트가 Pocketop 마이크를 지금 쓰는지 pactl 출력으로 가린다. {@link PulseWatch} 가 소스 쪽 일이 생길 때마다
 * {@link #QUERY} 를 돌려 그 출력을 넘긴다. 'Pocketop 마이크' 소스({@value #SOURCE})에 붙은 녹음 스트림(source-output) 가운데
 * 사람의 녹음만 센다:
 * <ul>
 * <li>다른 소스(출력의 monitor 등)에 붙은 것은 세지 않는다.</li>
 * <li>음량 막대를 그리는 peak-detect 스트림(KDE 소리 위젯 'PlasmaPA-VolumeMonitor', pavucontrol 'Peak detect')은 세지 않는다
 *     (위젯을 열기만 해도 폰 마이크가 켜지지 않게).</li>
 * </ul>
 * 연 프로그램 이름은 {@code application.process.binary} (없으면 {@code application.name}) — 머리줄 '마이크 사용 중 · chrome'.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class MicDemand {
    private MicDemand() { }

    /** pulse.pa 의 module-pipe-source 이름 */
    public static final String SOURCE = "pocketop_mic";
    /** 그 소스의 표본율 (48kHz s16le 모노, MicIn 이 쓰는 꼴) */
    public static final int RATE = 48000;
    static final String SEPARATOR = "--";
    /** 아직 소스에 이어지지 않은 녹음의 소스 번호 (PA_INVALID_INDEX) */
    private static final String UNLINKED = "4294967295";
    /**
     * 소스 목록(짧은 꼴, 탭으로 나뉜 칸), 나눔 줄, 녹음 스트림 목록(긴 꼴: 속성까지). 게스트 환경의 LANGUAGE=ko 를 지워 영어 머리말로 읽는다
     * (긴 꼴은 'Source Output #'·'Source:' 같은 머리말이 번역된다)
     */
    static final String QUERY = "export LC_ALL=C LANGUAGE=; pactl list short sources; echo " + SEPARATOR + "; pactl list source-outputs";

    /**
     * 센 결과: 사람의 녹음 스트림 수와 연 프로그램 이름들 (나온 순서, 겹치지 않게), 그리고 'Pocketop 마이크' 소스가 있는지
     * (true·false, 소스 목록을 못 읽었으면 null). 소스가 없으면 pulse.pa 의 module-pipe-source 가 실패한 것이다
     * ({@code .nofail} 이라 조용히 넘어간다)
     */
    static final class Users {
        final int count;
        final List<String> apps;
        final Boolean source;
        /** 다 센 것인가. 목록을 못 읽었거나, 아직 어느 소스에도 이어지지 않은 녹음이 있으면 거짓: 조금 뒤 다시 센다 */
        final boolean settled;
        Users(int count, List<String> apps) { this(count, apps, null, true); }
        Users(int count, List<String> apps, Boolean source, boolean settled) { this.count = count; this.apps = apps; this.source = source; this.settled = settled; }
        /** 머리줄에 붙일 이름 ("chrome", 여럿이면 "chrome, obs"). 모르면 null */
        String app() { return apps.isEmpty() ? null : String.join(", ", apps); }
    }

    /** {@link #QUERY} 의 출력을 센다 (stderr 가 섞여도 된다: 꼴이 맞지 않는 줄은 건너뛴다) */
    static Users users(String out) {
        String mic = null;
        boolean outputs = false, listed = false, linked = true;
        int n = 0;
        Set<String> apps = new LinkedHashSet<>();
        Stream s = null;
        for (String line : out.split("\n")) {
            String l = line.trim();
            if (!outputs) {
                if (l.equals(SEPARATOR)) { outputs = true; continue; }
                // 번호 · 이름 · 드라이버 · 꼴 · 상태
                String[] c = l.split("\t");
                if (c.length >= 2 && c[0].matches("\\d+")) {
                    listed = true;
                    if (c[1].equals(SOURCE)) mic = c[0];
                }
                continue;
            }
            if (l.startsWith("Source Output #")) {
                if (s != null && s.counts(mic)) { n++; if (s.app() != null) apps.add(s.app()); }
                linked &= s == null || !s.unlinked();
                s = new Stream();
                continue;
            }
            if (s == null) continue;
            if (l.startsWith("Source:")) s.source = l.substring("Source:".length()).trim();
            else if (l.startsWith("media.name = ")) s.mediaName = value(l);
            else if (l.startsWith("application.process.binary = ")) s.binary = value(l);
            else if (l.startsWith("application.name = ")) s.appName = value(l);
        }
        if (s != null && s.counts(mic)) { n++; if (s.app() != null) apps.add(s.app()); }
        linked &= s == null || !s.unlinked();
        return new Users(n, new ArrayList<>(apps), listed ? (Boolean) (mic != null) : null, listed && linked);
    }

    /** 속성 줄 'key = "값"' 의 값 */
    private static String value(String l) {
        String v = l.substring(l.indexOf(" = ") + 3).trim();
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) v = v.substring(1, v.length() - 1);
        return v;
    }

    /** 음량 막대용 스트림인가 (KDE plasma-pa 'PlasmaPA-VolumeMonitor', pavucontrol 'Peak detect') */
    static boolean peakDetect(String mediaName) {
        if (mediaName == null) return false;
        String m = mediaName.toLowerCase(Locale.ROOT);
        return m.contains("peak") || m.contains("volumemonitor") || m.contains("volume monitor");
    }

    private static final class Stream {
        String source, mediaName, binary, appName;
        boolean counts(String mic) { return mic != null && mic.equals(source) && !peakDetect(mediaName); }
        boolean unlinked() { return UNLINKED.equals(source) && !peakDetect(mediaName); }
        String app() { return binary != null && !binary.isEmpty() ? binary : appName != null && !appName.isEmpty() ? appName : null; }
    }
}
