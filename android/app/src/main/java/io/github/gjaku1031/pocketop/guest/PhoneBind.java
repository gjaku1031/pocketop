package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.phonefiles.PhoneStorage;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 폰의 사용자 폴더를 게스트에 가리고 보이는 묶기 ('우분투에서 폰 파일 쓰기', {@code phonefiles.PhoneFiles}).
 * <p>
 * <b>늘 rootfs 의 같은 이름으로 묶어 가리고</b>({@link #hide}), 켜져 있을 때 사용자가 쓰는 프로그램(데스크탑, 폰 터미널, 즐겨찾기)에만 폰의 것으로 바꾼다({@link #add}).
 * 훅은 폰 저장소를 제 이름으로 묶은 줄이 없으면 {@code /sdcard}·{@code /storage/emulated}·{@code /storage/self} 를 스스로 가리지만 (DroidDeck#4626),
 * SD 카드({@code /storage/<이름>})와 {@code /storage} 의 목록은 안드로이드로 지나가게 둔다 (상류 {@code hook/paths.c} 의 is_android_host_path). 그것까지 우리가 가린다.
 * <b>가리는 것은 그 이름뿐이다:</b> 폰을 가리키는 링크로는 가려도 닿는다. 끈 뒤에 막는 것은 안드로이드의 권한이다 ({@code phonefiles.PhoneFilesSwitch}).
 * <p>
 * 앱이 스스로 돌리는 것(백업 tar, 설치·지우기 스크립트, 소리, 원격)에는 켜져 있어도 늘 가린다: 묶기는 경로를 바꿔 흉내 낸 것이라 tar 의
 * {@code --one-file-system} 이 알아보지 못하고, rootfs 에 {@code sdcard} 폴더가 있으면 백업에 폰의 파일이 통째로 담긴다
 * (tools/hook-build/test/phone-files-test.sh 가 진짜 훅으로 본다).
 * 어디서 묶는지는 PhoneBindTest 가 소스를 훑어 지킨다. 안드로이드 API 를 쓰지 않는다.
 */
public final class PhoneBind {
    /** 훅이 읽는 묶기 목록의 환경 변수 */
    static final String VARIABLE = "DDNATV_BINDS";
    /** 게스트가 보는 자리 */
    @android.annotation.SuppressLint("SdCardPath")   // 게스트 안의 이름이다
    private static final String GUEST = "/sdcard";

    /** 가리는 두 이름: 폰 저장소와, SD 카드까지 든 {@code /storage} 전체 */
    @android.annotation.SuppressLint("SdCardPath")
    private static final List<String> HIDDEN = List.of("/sdcard", "/storage");

    private PhoneBind() { }

    /**
     * 폰 폴더를 가리는 묶기를 더한다: 게스트의 {@code /sdcard}·{@code /storage} 를 rootfs 의 같은 이름으로 (없으면 없는 폴더로 보인다).
     *
     * @param root rootfs 의 진짜 경로
     * @param b    더할 묶기 목록 ("호스트경로:게스트경로")
     */
    static void hide(File root, List<String> b) {
        for (String at : HIDDEN) {
            File own = new File(root, at.substring(1));
            // rootfs 의 것이 링크면 훅이 링크 너머(폰)로 묶는다: 없는 경로로 돌린다
            if (Files.isSymbolicLink(own.toPath())) own = new File(root, "etc/droiddeck/no-phone-files");
            b.add(own.getPath() + ":" + at);
        }
    }

    /**
     * 켜져 있으면 가린 것을 걷고 폰 폴더를 {@link #GUEST} 로 묶는다.
     * 폰 폴더를 제 이름으로도 묶는다: 훅은 그 줄을 폰 저장소가 켜졌다는 표시로 읽는다. 없으면 {@code /storage/self/primary} 같은 폰의 이름이 켜져 있어도 막힌다.
     *
     * @param binds "호스트경로:게스트경로" 를 | 로 이은 것 ({@link LinuxRuntime#binds})
     * @param on    폰 파일 쓰기가 켜져 있다
     * @return 켜져 있으면 폰 폴더가 보이는 목록, 꺼져 있으면 받은 그대로 (가린 채)
     */
    static String add(String binds, boolean on) {
        if (!on) return binds;
        List<String> out = new ArrayList<>();
        for (String b : binds.split("\\|"))
            if (HIDDEN.stream().noneMatch(at -> b.endsWith(":" + at)) && !b.startsWith(PhoneStorage.SHARED + ":")) out.add(b);
        for (String at : List.of(PhoneStorage.SHARED, GUEST)) out.add(PhoneStorage.SHARED + ":" + at);
        return String.join("|", out);
    }
}
