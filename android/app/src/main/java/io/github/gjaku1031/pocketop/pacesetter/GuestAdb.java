package io.github.gjaku1031.pocketop.pacesetter;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 게스트 우분투의 adb 를 띄운다 (ADR-0025). 우분투가 앱의 프로세스로 도는 판의 것이다.
 * 앱 files 폴더는 게스트에서도 같은 경로다 ({@code LinuxRuntime.binds}): 키와 소켓을 앱과 게스트가 같은 이름으로 본다.
 * 키는 linuxfs 밖이라 게스트에서 사용자가 쓰는 adb 와 섞이지 않는다.
 */
public final class GuestAdb extends LocalAdb {
    /** Debian adb 의 진짜 파일. /usr/bin/adb 는 이리로 가는 링크다: 설치 확인은 호스트에서 파일로 보므로 링크가 아닌 이 경로를 쓴다 */
    static final String ADB = "/usr/lib/android-sdk/platform-tools/adb";

    /** 이 판의 adb 로 정한다: 앱이 뜰 때, 무선 디버깅을 쓰는 다른 것보다 먼저 한 번 ({@link PhoneLinkFeed#plug}) */
    public static void plugIn() { PhoneLinkFeed.plug(c -> new GuestAdb(PhoneLinkFeed.home(c))); }

    GuestAdb(File home) { super(home); }

    /** 게스트가 설치돼 있다 (1단계 설치 전이면 false) */
    @Override boolean available() { return LinuxRuntime.available(); }

    /** 게스트에 adb 가 깔려 있다 */
    @Override boolean installed() { return available() && new File(LinuxRuntime.root(), ADB.substring(1)).isFile(); }

    @Override String serverFailed() { return Texts.get(R.string.pacer_adb_run); }

    @Override String commandFailed() { return Texts.get(R.string.pacer_guest_run, "adb"); }

    // ================= 설치 =================
    /**
     * 게스트에 adb 패키지를 깐다 (한 번, 몇 분). 목록이 낡아 패키지를 못 찾으면 apt-get update 뒤 한 번 더.
     * 앱이 설치한 우분투는 1단계(pocketop-guest-setup)가 adb 를 함께 깔아 이 길을 쓰지 않는다. 예전에 손으로 넣은 우분투용이다.
     */
    @Override String install() {
        List<String> install = List.of("-y", "--no-install-recommends",
                "-o", "Dpkg::Options::=--force-confdef", "-o", "Dpkg::Options::=--force-confold", "install", "adb");
        PhoneLink.Run r = apt(install, TimeUnit.MINUTES.toMillis(10));
        if (!installed() && r.out().contains("Unable to locate package")) {
            apt(List.of("update"), TimeUnit.MINUTES.toMillis(5));
            r = apt(install, TimeUnit.MINUTES.toMillis(10));
        }
        Log.i(MonitorPacesetter.TAG, "apt-get install adb → 종료 " + r.exit() + (r.timedOut() ? " (시간 초과)" : "") + ": " + AdbCommands.tail(r.out(), 4));
        return AdbCommands.tail(r.out(), 2);
    }

    // ================= 실행 =================
    /**
     * bash 를 거쳐 exec 한다: 그래야 훅이 RUNPATH 디렉터리를 라이브러리 경로에 넣는다 (F-10, GuiService 의 pulseaudio 와 같다).
     * Debian adb 는 RUNPATH {@code /usr/lib/aarch64-linux-gnu/android} 의 libbase·libcutils… 를 쓴다. ld.so 로 바로 띄우면 못 찾는다.
     * exec 라 프로세스는 그대로 adb 다 (죽이면 adb 가 죽는다).
     */
    private static ProcessBuilder process(String program, List<String> args) {
        List<String> a = new ArrayList<>(List.of("-c", "exec \"$0\" \"$@\"", program));
        a.addAll(args);
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", a.toArray(new String[0]));
        pb.redirectErrorStream(true);
        return pb;
    }

    @Override ProcessBuilder adb(List<String> args) {
        ProcessBuilder pb = process(ADB, args);
        // adb 만: 키·known hosts 를 Pocketop 전용 폴더에 (adb 는 $HOME/.android 를 쓴다)
        pb.environment().put("HOME", home.getPath());
        return pb;
    }

    private PhoneLink.Run apt(List<String> args, long timeoutMs) {
        ProcessBuilder pb = process("/usr/bin/apt-get", args);
        pb.environment().put("DEBIAN_FRONTEND", "noninteractive");
        return exec(pb, timeoutMs, Texts.get(R.string.pacer_guest_run, "apt-get"));
    }
}
