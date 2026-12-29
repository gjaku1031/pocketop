package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * DD-Turnip 을 게스트에 넣는 일({@link #install}, 2단계와 갈아 끼우기가 같이 쓴다)과,
 * 이미 깔린 데스크톱의 것을 앱에 박힌 판({@link GuestManifest#TURNIP})으로 맞출지 정한다 (메인 결정 12-20).
 * 드라이버는 2단계에서만 깔려, 앱을 올려도 옛 판이 남는다. 판이 다르면 드라이버 zip(약 6 MB)만 받아 갈아 끼운다: 팩은 다시 받지 않는다.
 * {@link #KEPT} 의 판이 깔려 있으면 판이 달라도 그대로 둔다.
 * 깔린 판은 설치가 라이선스 폴더에 함께 넣는 linux/meta.json 의 driverVersion 이다. 표시가 없으면 옛 판으로 본다.
 * 데스크톱이 도는 동안에는 갈아 끼우지 않는다 (다음에 앱이 뜰 때나 '우분투 갱신' 때 다시 본다).
 * 언제 받고 언제 넣는지는 {@link DriverAfterInstall} 이 한다. 여기는 폰 없이 시험한다 (TurnipUpdateTest, TurnipInstallTest)
 */
final class TurnipUpdate {
    private static final String TAG = "PocketopGuestInstall";   // 설치의 로그와 한 이름

    private TurnipUpdate() { }

    /** 깔린 판의 표시 (rootfs 기준). {@link #install} 이 드라이버·ICD 를 넣은 뒤 마지막에 바꾼다 */
    static final String META = "usr/share/licenses/dd-turnip/linux/meta.json";

    /** 할 일 */
    enum Plan {
        /** 데스크톱이 깔려 있지 않다: 드라이버는 2단계가 함께 넣는다 */
        NO_DESKTOP,
        /** 깔린 판이 박힌 판과 같거나 그대로 두는 판이다 */
        CURRENT,
        /** 판이 다르지만 데스크톱이 돌고 있다: 다음에 */
        DESKTOP_RUNNING,
        /** 받아서 갈아 끼운다 */
        REPLACE
    }

    /**
     * 깔려 있으면 박힌 판으로 바꾸지 않는 판들. 1.9.0 은 새로 까는 폰만 받는다 (12-26 사용자가 미룸): 상류가 1.8.0 을 더는 주지 않아 박힌 판만 올랐다.
     * 미룬 것을 풀 때 비운다
     */
    static final Set<String> KEPT = Set.of("DD-Turnip-v1.8.0");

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
        if (wanted.equals(installed) || kept(installed)) return Plan.CURRENT;
        return running ? Plan.DESKTOP_RUNNING : Plan.REPLACE;
    }

    /**
     * @param installed 깔린 판 ({@link #installed}), 모르면 null
     * @return 박힌 판과 달라도 그대로 둔다
     */
    static boolean kept(String installed) { return installed != null && KEPT.contains(installed); }

    /** DD-Turnip 의 Vulkan ICD 파일: 원본은 저장소 guest/assets/turnip/ (assets 에 묶임), 게스트 안 자리는 아래 */
    static final String ICD_ASSET = "turnip/ddturnip1_icd.json", ICD = "usr/local/share/vulkan/icd.d/ddturnip1_icd.json";
    /**
     * 게스트 안 DD-Turnip 드라이버 자리. 폴더 이름에 판을 넣지 않는다: 판은 {@link GuestManifest#TURNIP} 한 곳에만 두고,
     * 판을 올려도 ICD(guest/assets/turnip/, library_path 가 이 자리)와 폴더를 다시 바꾸지 않게.
     * 깔린 판은 함께 넣는 usr/share/licenses/dd-turnip/linux/meta.json 의 driverVersion 으로 본다
     */
    static final String LIB = "usr/local/lib/dd-turnip/libvulkan_freedreno.so";
    /** 예전 판이 쓰던 드라이버 폴더: 새 드라이버와 ICD 를 넣은 뒤 지운다 (1.0 은 판이 든 이름이었다) */
    static final String[] OLD_DIRS = {"usr/local/lib/dd-turnip-1.0"};

    /**
     * DD-Turnip zip 에서 리눅스(glibc)용 드라이버와 라이선스만 꺼내고, 그 드라이버를 가리키는 ICD 파일을 넣는다 (ADR-0006).
     * ICD 는 드라이버와 함께만 넣는다: 1단계 rootfs 에 ICD 만 있으면 pocketop-desktop.sh 가 없는 드라이버를 고른다.
     * 이미 깐 게스트(2단계 다시)에서도 늘 덮어쓴다 — 판을 비교하지 않는다: 받은 zip 은 고정 sha256 을 거친 이번 판뿐이다.
     * 순서는 드라이버 → ICD → 판 표시(linux/meta.json) → 옛 폴더 지우기: 중간에 끊겨도 ICD 는 늘 있는 드라이버를 가리키고,
     * 표시가 옛 판이면 {@link #plan} 이 다음에 다시 넣는다.
     * @return 지우지 못한 옛 폴더 (root 기준). 아무도 가리키지 않으니 2단계를 실패로 만들지 않는다
     */
    static List<String> install(File zip, File root, InputStream icdAsset) throws IOException {
        File lib = new File(root, LIB);
        File licenses = new File(root, "usr/share/licenses/dd-turnip");
        File meta = new File(root, META), metaNew = null;
        boolean found = false;
        try (ZipInputStream z = new ZipInputStream(new FileInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (e.isDirectory()) continue;
                String name = TarExtract.clean(e.getName());
                File to;
                if (name.equals("linux/libvulkan_freedreno.so")) { to = lib; found = true; }
                else if (name.equals("NOTICE") || name.equals("linux/meta.json") || name.startsWith("LICENSES/")) to = new File(licenses, name);
                else continue;
                GuestInstall.mkdirs(to.getParentFile());
                File tmp = new File(to.getParentFile(), "." + to.getName() + ".pocketop-new");
                try (OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[1 << 16];
                    for (int n; (n = z.read(buf)) > 0; ) out.write(buf, 0, n);
                }
                if (to == lib) tmp.setExecutable(true, false);
                if (to.equals(meta)) { metaNew = tmp; continue; }   // 판 표시는 맨 끝에 (아래)
                if (!tmp.renameTo(to)) throw new IOException("넣지 못함: " + to);
            }
        }
        if (!found) {
            if (metaNew != null) metaNew.delete();
            throw new ShownFailure(() -> Texts.get(R.string.install_gpu_empty));
        }
        File icd = new File(root, ICD);
        GuestInstall.mkdirs(icd.getParentFile());
        File tmp = new File(icd.getParentFile(), "." + icd.getName() + ".pocketop-new");
        Files.copy(icdAsset, tmp.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if (!tmp.renameTo(icd)) throw new IOException("넣지 못함: " + icd);
        // 깔린 판의 표시({@link #installed})는 드라이버와 ICD 를 다 넣은 뒤에 바꾼다: 도중에 끊기면 옛 판으로 읽혀 다음에 다시 한다
        if (metaNew != null && !metaNew.renameTo(meta)) throw new IOException("넣지 못함: " + meta);
        // 이제 아무도 가리키지 않는 옛 판: 남겨 두면 어느 판이 도는지 헷갈린다 (돌던 프로그램은 지운 파일을 그대로 쥐고 돈다)
        List<String> left = new ArrayList<>();
        for (String old : OLD_DIRS) {
            try {
                Trees.removeTree(new File(root, old));
            } catch (IOException e) {
                Log.w(TAG, "옛 DD-Turnip 폴더를 지우지 못함: " + old, e);
                left.add(old);
            }
        }
        return left;
    }
}
