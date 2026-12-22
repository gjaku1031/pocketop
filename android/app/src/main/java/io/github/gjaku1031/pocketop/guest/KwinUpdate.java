package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 깔린 KWin 을 고친 것({@link GuestManifest#KWIN})으로 바꿀지 정한다 (ADR-0084, F-181, UPSTREAM.md U-21).
 * 팩의 KWin 6.6 은 전체 화면 프로그램의 버퍼를 돌려주지 않을 때가 있어 그 프로그램이 멈춘다. 데스크톱 팩을 다시 받지 않고 KWin 꾸러미만 바꾼다.
 * <p>
 * 바꾸는 것은 <b>우리가 아는 판</b>({@link #KNOWN}: 팩이 깐 것과 우리 것)일 때뿐이다. 판의 높낮이를 재지 않는다: 사람이 apt 로 올린 것,
 * 팩이 더 새 KWin 으로 바뀐 것은 모르는 판이라 저절로 손대지 않는다. 그래서 상류의 고침이 든 6.7 이 오면 이 일은 스스로 물러난다.
 * 판정은 안드로이드 없이 돈다 (KwinUpdateTest)
 */
final class KwinUpdate {
    private KwinUpdate() { }

    /** 우분투의 KWin 꾸러미 판 앞에 늘 붙는 것. 파일 이름에는 넣지 않는다: 이름에 콜론이 있으면 apt 가 그 deb 를 말없이 건너뛴다 */
    private static final String EPOCH = "4:";
    /** 지금 팩(ubuntu-r1-rc7)의 KWin ({@link #EPOCH} 를 뺀 것. 아래도 같다) */
    static final String PACK = "6.6.7-0ubuntu0.1+droiddeck1";
    /** 상류의 고침을 얹은 libkwin6. tools/kwin-build/build.sh 의 판과 같다 (KwinUpdateTest 가 견준다) */
    static final String FIXED = PACK + "+pocketop1";
    /** 옛 팩(rc5 까지)의 KWin. 이미 깐 폰은 팩을 다시 받아도 KDE 가 처음 것 그대로다 (ADR-0024) */
    private static final String OLD_PACK = "6.6.6-0ubuntu0.1+droiddeck1";
    private static final Set<String> KNOWN = Set.of(OLD_PACK, PACK, FIXED);

    /** 할 일 */
    enum Plan {
        /** 데스크톱이 없다 */
        NO_DESKTOP,
        /** 이미 고친 것이다 */
        CURRENT,
        /** 모르는 판이 섞였다 (사람이 올렸거나 팩이 바뀜): 손대지 않는다 */
        LEAVE,
        /** 바꾼다 */
        REPLACE
    }

    /**
     * 깔린 KWin 꾸러미들의 판을 읽는다. 수 MB 의 상태 파일을 흘려 읽으므로 뒷 스레드에서.
     *
     * @param root rootfs
     * @return 꾸러미 이름 → 판과 상태 ({@link GuestManifest#KWIN} 의 꾸러미만)
     */
    static Map<String, DpkgStatus.Entry> installed(File root) {
        List<String> names = new ArrayList<>();
        for (GuestManifest.Pin p : GuestManifest.KWIN) names.add(name(p));
        return DpkgStatus.versions(new File(root, "var/lib/dpkg/status"), names);
    }

    /**
     * @param have    {@link #installed}
     * @param desktop 데스크톱이 깔려 있다 ({@link GuestState#desktopUsable})
     * @return 할 일
     */
    static Plan plan(Map<String, DpkgStatus.Entry> have, boolean desktop) {
        if (!desktop) return Plan.NO_DESKTOP;
        for (GuestManifest.Pin p : GuestManifest.KWIN) {
            DpkgStatus.Entry e = have.get(name(p));
            if (e == null || !known(e.version())) return Plan.LEAVE;
        }
        return needed(have).isEmpty() ? Plan.CURRENT : Plan.REPLACE;
    }

    /**
     * @param have {@link #installed}
     * @return 받아서 깔 deb. 판이 다르거나, 깔다 끊겨 끝나지 않은 꾸러미의 것
     */
    static List<GuestManifest.Pin> needed(Map<String, DpkgStatus.Entry> have) {
        List<GuestManifest.Pin> out = new ArrayList<>();
        for (GuestManifest.Pin p : GuestManifest.KWIN) {
            DpkgStatus.Entry e = have.get(name(p));
            if (e == null || !e.ok() || !(EPOCH + p.name.substring(p.name.indexOf('_') + 1)).equals(e.version())) out.add(p);
        }
        return out;
    }

    private static boolean known(String version) { return version.startsWith(EPOCH) && KNOWN.contains(version.substring(EPOCH.length())); }

    /** @return 고정값의 꾸러미 이름 ("libkwin6_6.6.7…" 의 앞) */
    private static String name(GuestManifest.Pin p) { return p.name.substring(0, p.name.indexOf('_')); }
}
