package io.github.gjaku1031.pocketop.backup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 백업을 한 번 끝까지 읽어 안 것 ({@link ImportReader}). 여기까지는 아무것도 바꾸지 않았다. 둘째로 읽으며 옮기는 {@link HomeSender} 와 끝의 알림({@link ImportReport})이 쓴다.
 */
final class ImportPlan {
    /** 홈 밖에서 모은 것을 두는 폴더 (홈 바로 아래). 영어인 까닭: 터미널에서 치는 이름이다 */
    static final String KEPT_DIR = "from-old-ubuntu";

    int format;
    /** 만든 앱. 머리표가 없던 예전 백업이면 null */
    String pkg;
    /** 우분투가 들었나. 설정만 든 백업이면 거짓 */
    boolean guest;
    String prefs;
    boolean appFiles;

    /** 옮길 항목과 그것이 디스크에서 차지할 바이트 (4KB 단위로 올린 것) */
    long items, bytes;
    /** 홈에서 빼는 것 가운데 내용을 봐야 안 것 (홈 기준) */
    final Set<String> homeDrop = new HashSet<>();
    /** 모아 둘 것 (우분투의 절대 경로) */
    final Set<String> keep = new HashSet<>();
    /** 모아 둘 폴더의 이름. 홈에 같은 이름이 있으면 뒤에 수가 붙는다 */
    String keptDir = KEPT_DIR;

    /** 직접 깐 꾸러미의 이름. 목록이 없는 백업(0.7.1 까지)이면 null */
    List<String> packages;
    /** 지금 판의 데스크탑과 함께 깔려 있던 것 가운데 스스로 다시 까는 것, 이름만 알리는 것 */
    final List<String> basics = new ArrayList<>(), bundled = new ArrayList<>();
    final List<AptSource> sources = new ArrayList<>();
    /** 키가 백업에 없어 옮길 수 없는 저장소의 주소 */
    final List<String> keyless = new ArrayList<>();

    /** root 라서 넣었던 {@code --no-sandbox} 가 남은 실행 항목, 앞 앱의 폴더 경로가 적힌 파일 (홈 기준) */
    final List<String> noSandbox = new ArrayList<>(), oldPaths = new ArrayList<>();
    int oldPathCount;
    boolean wine, appImages;
    /** 대상이 백업에 없어 만들 수 없는 하드 링크, 소켓·파이프·장치 */
    int lostLinks, special;
}
