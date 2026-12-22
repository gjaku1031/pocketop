package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 이미 깔린 데스크톱의 DD-Turnip 을 앱에 박힌 판({@link GuestManifest#TURNIP})으로 맞출지 정한다 (메인 결정 12-20).
 * 드라이버는 2단계에서만 깔려, 앱을 올려도 옛 판이 남는다. 판이 다르면 드라이버 zip(약 6 MB)만 받아 갈아 끼운다: 팩은 다시 받지 않는다.
 * 깔린 판은 설치가 라이선스 폴더에 함께 넣는 linux/meta.json 의 driverVersion 이다. 표시가 없으면 옛 판으로 본다.
 * 데스크톱이 도는 동안에는 갈아 끼우지 않는다 (다음에 앱이 뜰 때나 '우분투 갱신' 때 다시 본다).
 * 판정은 안드로이드 없이 돈다 (TurnipUpdateTest)
 */
final class TurnipUpdate {
    private TurnipUpdate() { }

    /** 깔린 판의 표시 (rootfs 기준). {@link GuestInstall#installTurnip} 이 드라이버·ICD 를 넣은 뒤 마지막에 바꾼다 */
    static final String META = "usr/share/licenses/dd-turnip/linux/meta.json";

    /** 할 일 */
    enum Plan {
        /** 데스크톱이 깔려 있지 않다: 드라이버는 2단계가 함께 넣는다 */
        NO_DESKTOP,
        /** 깔린 판이 박힌 판과 같다 */
        CURRENT,
        /** 판이 다르지만 데스크톱이 돌고 있다: 다음에 */
        DESKTOP_RUNNING,
        /** 받아서 갈아 끼운다 */
        REPLACE
    }

    private static final Pattern VERSION = Pattern.compile("\"driverVersion\"\\s*:\\s*\"([^\"]+)\"");

    /**
     * @param root rootfs
     * @return 깔린 DD-Turnip 판 (예: DD-Turnip-v1.4.0). 표시가 없거나 읽을 수 없으면 null
     */
    static String installed(File root) {
        File meta = new File(root, META);
        try {
            if (!meta.isFile()) return null;
            Matcher m = VERSION.matcher(new String(Files.readAllBytes(meta.toPath()), StandardCharsets.UTF_8));
            return m.find() ? m.group(1) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * @param installed 깔린 판 ({@link #installed}), 모르면 null (옛 판으로 본다)
     * @param wanted 앱에 박힌 판 ({@link GuestManifest#TURNIP} 의 이름)
     * @param desktop 데스크톱이 깔려 있다 ({@link GuestState#desktopUsable})
     * @param running 데스크톱이 돌고 있다 ({@link DesktopRunning})
     * @return 할 일
     */
    static Plan plan(String installed, String wanted, boolean desktop, boolean running) {
        if (!desktop) return Plan.NO_DESKTOP;
        if (wanted.equals(installed)) return Plan.CURRENT;
        return running ? Plan.DESKTOP_RUNNING : Plan.REPLACE;
    }
}
