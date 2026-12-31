package io.github.gjaku1031.pocketop.door;

import io.github.gjaku1031.pocketop.BuildConfig;

/**
 * 셸 uid 의 상주가 쓰는 파일의 자리. 이 폴더는 앱마다 나뉘지 않아 이름에 판의 이름이 붙는다: 한 폰에 지금 판과 avf 판이 같이 깔려도
 * 서로의 포트 파일과 기록을 덮지 않는다. 상주 프로세스는 이름이 아니라 진입 클래스로 찾으므로({@link Residents}) 두 판 가운데 나중에 켠 쪽의 것만 남는다
 */
public final class ShellFiles {
    /** 폴더와 이름의 앞부분. 뒤에 {@code worker.port} 같은 이름을 붙인다 */
    public static final String AT = "/data/local/tmp/" + BuildConfig.SHELL_NAME + "-";

    private ShellFiles() { }
}
