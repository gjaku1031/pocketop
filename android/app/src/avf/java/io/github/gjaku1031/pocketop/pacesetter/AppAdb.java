package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 앱에 담긴 adb 를 띄운다 (ADR-0086). 우분투가 가상 머신에서 도는 판의 것이다: 가상 머신을 켤 권한부터 adb 로 받아야 해서 우분투 안의 adb 를 쓸 수 없다.
 * <ul>
 * <li>프로그램은 {@code tools/adb-build} 가 짓는다. 안드로이드가 실행을 허락하는 자리는 APK 의 네이티브 라이브러리를 푼 폴더뿐이라
 *   이름이 {@value #PROGRAM} 이다.</li>
 * <li>키가 있는 폴더는 앱의 것이라 가상 머신 안의 프로그램은 읽지 못한다.</li>
 * </ul>
 */
public final class AppAdb extends LocalAdb {
    static final String PROGRAM = "libpocketop_adb.so";

    private final File program;

    /** 이 판의 adb 로 정한다: 앱이 뜰 때, 무선 디버깅을 쓰는 다른 것보다 먼저 한 번 ({@link PhoneLinkFeed#plug}) */
    public static void plugIn() {
        PhoneLinkFeed.plug(c -> new AppAdb(PhoneLinkFeed.home(c), new File(c.getApplicationInfo().nativeLibraryDir)));
    }

    /**
     * @param home       adb 의 HOME (앱 전용 폴더)
     * @param libraryDir APK 의 네이티브 라이브러리가 풀린 폴더 ({@code ApplicationInfo.nativeLibraryDir})
     */
    AppAdb(File home, File libraryDir) {
        super(home);
        program = new File(libraryDir, PROGRAM);
    }

    @Override boolean available() { return true; }

    @Override boolean installed() { return program.canExecute(); }

    /** 깔 것이 없다: APK 에 없으면 앱을 잘못 지은 것이다 */
    @Override String install() { return PROGRAM; }

    @Override ShownText notInstalled(String out) { return ShownText.of(R.string.pacer_app_adb_run); }

    @Override String serverFailed() { return Texts.get(R.string.pacer_app_adb_run); }

    @Override String commandFailed() { return serverFailed(); }

    /** 안드로이드에서 바로 도는 adb 는 서버가 없으면 명령이 제 손으로 띄운다: 앱이 띄운 서버가 죽었어도 내려야 한다 */
    @Override public boolean mayLeaveServer() { return serverStarted(); }

    @Override ProcessBuilder adb(List<String> args) {
        List<String> a = new ArrayList<>(List.of(program.getPath()));
        a.addAll(args);
        ProcessBuilder pb = new ProcessBuilder(a);
        Map<String, String> env = pb.environment();
        env.put("HOME", home.getPath());
        // 안드로이드에는 /tmp 가 없다
        env.put("TMPDIR", home.getPath());
        // 이 폰의 무선 디버깅에만 붙는다: USB 기기와, 127.0.0.1 의 에뮬레이터 포트 열여섯을 훑지 않는다
        env.put("ADB_USB", "0");
        env.put("ADB_EMU", "0");
        pb.redirectErrorStream(true);
        return pb;
    }
}
