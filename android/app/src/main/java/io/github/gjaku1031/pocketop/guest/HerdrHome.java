package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 앱이 herdr(머신 붙기)를 준비해 주던 홈인가 (#144). 머신 붙기는 확장으로 나갈 것이라 새 우분투에는 넣지 않고, 쓰던 우분투에서만 그대로 이어 간다.
 * 표시는 예전 판이 모든 홈의 ~/.bashrc 에 쓴 우리 블록이다: 백업과 '홈 남기고 다시 설치' 에도 따라가고, 사용자가 그 블록을 지우면 꺼진다.
 * 안드로이드 API 를 쓰지 않는다 (HerdrHomeTest).
 */
public final class HerdrHome {
    /** 블록의 첫 줄 (herdr/HerdrGuestText.BASH_BLOCK) */
    @NotShown("게스트 파일에 쓰는 표시 줄과 주석")
    public static final String BASH_START = "# >>> Pocketop: herdr alias (Pocketop 이 고쳐 씀) >>>";
    /** 잠깐 쓴 대상 이름 블록의 첫 줄 (2f288c1f 빌드) */
    @NotShown("게스트 파일에 쓰는 표시 줄과 주석")
    public static final String OLD_BASH_START = "# >>> Pocketop: herdr 대상";

    private HerdrHome() { }

    /** 있는 .bashrc 를 읽지 못하면 쓰던 홈으로 본다: 쓰던 사람의 것을 잘못 치우지 않게 */
    static boolean of(File home) {
        File bashrc = new File(home, ".bashrc");
        if (!bashrc.isFile()) return false;
        String text;
        try {
            text = new String(Files.readAllBytes(bashrc.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return true;
        }
        for (String line : text.split("\n")) if (line.startsWith(BASH_START) || line.startsWith(OLD_BASH_START)) return true;
        return false;
    }
}
