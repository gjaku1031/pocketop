package io.github.gjaku1031.pocketop.guest;

import java.util.ArrayList;
import java.util.List;

/**
 * 게스트를 만들 때 받는 것들의 고정값: 주소·크기·sha256 (ADR-0024).
 * 폰은 받은 파일의 sha256 이 여기 값과 같을 때만 쓴다. 값을 바꾸는 것 = 새 판을 내는 것이고, 새로 설치하는 사람에게만 닿는다
 * (이미 깐 사람은 apt 로 따라간다).
 * 받는 곳은 아래의 "받는 곳" 상수에만 적는다. 파일마다 둘 이상을 차례로 해 본다: 12-28 에 상류의 GitHub 조직이 통째로 없어졌다 (ADR-0024).
 * base 값을 바꿀 땐 tools/rootfs/verify-base.sh 로 Canonical 서명을 확인한다 (이 파일의 BASE_* 줄을 읽는다 — 줄 모양을 지킬 것).
 */
public final class GuestManifest {
    private GuestManifest() { }

    /** 받을 파일 하나 */
    public static final class Pin {
        public final String name, sha256;
        /** 받을 주소들. 앞의 것부터 해 보고, 어느 것이든 내용은 {@link #sha256} 과 같아야 한다. 비었으면 지금은 받을 곳이 없다 */
        public final List<String> urls;
        public final long size;
        /** 서버의 파일은 더 크고 앞의 {@link #size} 바이트만 받는다. sha256 도 그 앞부분의 것이다 */
        public final boolean head;

        /**
         * 주소가 하나인 고정값.
         *
         * @param name   받은 파일 이름의 앞 ({@code Fetch.file})
         * @param url    받을 주소
         * @param sha256 내용의 sha256 (소문자 16진)
         * @param size   바이트
         */
        public Pin(String name, String url, String sha256, long size) { this(name, List.of(url), sha256, size); }

        /**
         * 받을 곳이 여럿인 고정값.
         *
         * @param name   받은 파일 이름의 앞 ({@code Fetch.file})
         * @param urls   받을 주소들, 해 볼 차례대로
         * @param sha256 내용의 sha256 (소문자 16진)
         * @param size   바이트
         */
        public Pin(String name, List<String> urls, String sha256, long size) { this(name, urls, sha256, size, false); }

        private Pin(String name, List<String> urls, String sha256, long size, boolean head) {
            this.name = name;
            this.urls = List.copyOf(urls);
            this.sha256 = sha256;
            this.size = size;
            this.head = head;
        }

        /**
         * 큰 파일의 앞부분만 받는 고정값.
         *
         * @param name   받은 파일 이름의 앞 ({@code Fetch.file})
         * @param urls   받을 주소들, 해 볼 차례대로. 앞부분만 잘라 올린 파일이어도 된다
         * @param sha256 앞부분의 sha256 (소문자 16진)
         * @param size   받을 바이트
         * @return 고정값
         */
        static Pin head(String name, List<String> urls, String sha256, long size) { return new Pin(name, urls, sha256, size, true); }
    }

    // 받는 곳. DroidDeck 의 부품은 GitLab 이 첫째다 (packages/generic/release-files/<태그>/<파일>). 저장소 번호: DroidDeck-Components 90847639, Drivers 90847668
    private static final String COMPONENTS = "https://gitlab.com/api/v4/projects/90847639/packages/generic/release-files/ubuntu-r1-rc9/";
    private static final String DRIVERS = "https://gitlab.com/api/v4/projects/90847668/packages/generic/release-files/DD-Turnip-v1.9.0/";
    /** 둘째: 우리 Release 에 올린 같은 파일들의 폴더. 아직 올리지 않아 비었고, 비면 건너뛴다. 끝은 / 로 */
    private static final String MIRROR = "";

    /**
     * @param file   파일 이름. 어느 곳에서나 같다
     * @param places 받는 곳들 (끝이 /), 해 볼 차례대로. 빈 것은 건너뛴다
     * @return 받을 주소들
     */
    static List<String> from(String file, String... places) {
        List<String> urls = new ArrayList<>();
        for (String p : places) if (!p.isEmpty()) urls.add(p + file);
        return urls;
    }

    // 1단계: Canonical 공식 Ubuntu base (cdimage.ubuntu.com, SHA256SUMS.gpg 서명 확인: 2026-11-30)
    static final String BASE_ID = "ubuntu-base-26.04.1";
    static final String BASE_URL = "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/ubuntu-base-26.04.1-base-arm64.tar.gz";
    static final String BASE_SHA256 = "5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd";
    static final long BASE_SIZE = 35092106L;
    public static final Pin BASE = new Pin(BASE_ID, BASE_URL, BASE_SHA256, BASE_SIZE);

    /** 2단계: DroidDeck 의 KDE Plasma 데스크탑 팩 (DroidDeck-Components 의 릴리스, GPL-3.0 + 우분투 패키지) */
    public static final Pin DESKTOP = new Pin("ubuntu-r1-rc9-desktop", from("ubuntu-r1-rc9-desktop.tar.zst", COMPONENTS, MIRROR),
            "d090cab71b4375db43d7ac5661ec2de0824de05d9b86670f76291b25560e4544", 824140969L);

    /**
     * 2단계: 팩과 같은 판의 Mesa deb 가 든 묶음. DroidDeck 은 rc9 부터 deb 를 따로 내지 않고 런타임 묶음(378 MB) 안에만 둔다
     * (var/lib/droiddeck/apt/). 그 deb 들이 앞쪽에 있어 앞 64 MB 만 받고, pocketop-desktop-install 이 꺼내며 하나씩 sha256 을 본다
     */
    static final Pin DEBS = Pin.head("ubuntu-r1-rc9-debs", from("ubuntu-r1-rc9.tar.zst", COMPONENTS, MIRROR),
            "124b7731a007334c5dbe51f2c8203d6cf0ea0c6819108393bccfd7bab747c762", 64L << 20);

    /**
     * 2단계: 게스트 Vulkan 드라이버 DD-Turnip (DroidDeck 의 Drivers 릴리스, zip 안의 linux/libvulkan_freedreno.so 만 쓴다, ADR-0006).
     * 새로 까는 폰만 이 판을 받는다: 이미 깔린 판을 어떻게 할지는 {@link TurnipUpdate} 가 정한다.
     * 값을 바꾸면 tools/ci/turnip-pin-check.py 가 CI 에서 받아 크기·sha256·zip 안 경로를 본다 (아래 두 줄과 위 DRIVERS 의 모양을 지킬 것)
     */
    public static final Pin TURNIP = new Pin("DD-Turnip-v1.9.0", from("DD-Turnip-v1.9.0.zip", DRIVERS, MIRROR),
            "842cd6b9b3a3325d18cb6e78fdef012253fded2be420b121c41df84d5eb85e90", 6020136L);

    /**
     * 고친 KWin (ADR-0084, UPSTREAM.md U-21): 직접 넘긴 화면 버퍼를 잃어버리지 않게 상류의 고침을 얹은 libkwin6.
     * 이름은 "꾸러미_판" 이다: {@link KwinUpdate} 가 이것으로 바랄 판을 안다. libkwin6 만 우리가 지은 것이고(tools/kwin-build/build.sh),
     * 나머지는 팩과 같은 DroidDeck 릴리스의 것이라 지금 팩이면 이미 그 판이다. 옛 팩(rc5 까지)으로 깐 폰만 셋도 있어야 하는데,
     * 상류가 deb 를 따로 내지 않아 지금은 받을 곳이 없다: {@link #MIRROR} 를 채우기 전에는 그런 폰의 KWin 을 그대로 둔다.
     */
    static final Pin[] KWIN = {
            new Pin("libkwin6_" + KwinUpdate.FIXED,
                    "https://github.com/gjaku1031/pocketop/releases/download/kwin-6.6.7-1/libkwin6_6.6.7-0ubuntu0.1%2Bdroiddeck1%2Bpocketop1_arm64.deb",
                    "12186928dc04cf6b1c230dcd4595ba1aa152986e411602cfc8d1b528a1f6093b", 2419812L),
            new Pin("kwin-common_" + KwinUpdate.PACK, from("kwin-common_6.6.7-0ubuntu0.1+droiddeck1_arm64.deb", MIRROR),
                    "9dbda3569bd13c63885ba6e4e17dca87bcbfbad04a6a06535d2cf90973ee9a74", 2164164L),
            new Pin("kwin-data_" + KwinUpdate.PACK, from("kwin-data_6.6.7-0ubuntu0.1+droiddeck1_all.deb", MIRROR),
                    "0c234ec6db99dc8332acc42f67585a9cfd37474be30bf2cfe392ee29eb66b79b", 5659190L),
            new Pin("kwin-wayland_" + KwinUpdate.PACK, from("kwin-wayland_6.6.7-0ubuntu0.1+droiddeck1_arm64.deb", MIRROR),
                    "070f4c07a5316ee9a0ce207d08e26a6bab2e4c6b160b118ce08e6a7a11b3bd2d", 448760L)};

    /**
     * 우분투 영상을 폰의 하드웨어 해독기로 푸는 부품 (ADR-0085): VA-API 드라이버와 데몬 한 벌. 우리가 짓는다 (tools/video-decode-build/build.sh).
     * 이름이 게스트의 폴더 이름이다 ({@link VideoDecode}): 속이 바뀌면 이름의 수를 올린다
     */
    static final Pin VIDEO_DECODE = new Pin("video-decode-3",
            "https://github.com/gjaku1031/pocketop/releases/download/video-decode-3/video-decode-3.zip",
            "ce7a0db4a7f92b5690b5b3ea8b2c54105a847fee0651cd12e953f0494d1fae57", 4_229_207);

    /** 1단계가 받는 양 (base 35 MB + apt 로 채우는 것). 모바일 데이터면 시작 전에 보이고 묻는다 */
    public static final long STAGE1_DOWNLOAD = 100L << 20;
    /** 1단계에 필요한 빈 공간 (받는 것 약 90 MB + 설치 뒤 약 350 MB, 여유 포함) */
    public static final long STAGE1_FREE = 700L << 20;
    /** 2단계가 받는 양 (팩과 Mesa 0.9 GB + apt 로 채우는 것). 한국어면 번역이 더 있다: {@link #desktopDownload} */
    static final long STAGE2_DOWNLOAD = 1100L << 20;
    /** 한국어 번역: pocketop-desktop-install 이 깔린 패키지의 deb 를 다시 받아 번역만 꺼낸다. 영어면 받지 않는다 */
    static final long TRANSLATIONS_DOWNLOAD = 140L << 20;
    /** 데스크탑과 함께 까는 Wine 이 받는 양 (Hangover 308 MB + FEX 2 MB + 글꼴 등, pocketop-wine-install) */
    static final long WINE_DOWNLOAD = 330L << 20;
    /** 2단계에 필요한 빈 공간 (팩 0.9 GB 를 받아 둔 채로 푼다: 푼 것 약 3.3 GB + apt 로 채우는 것 + Wine 약 0.9 GB) */
    public static final long STAGE2_FREE = 6400L << 20;

    /**
     * 2단계가 받는 양 (Wine 포함). 데이터 요금 확인 모달과 설치 가이드의 글에 쓴다.
     *
     * @param language 게스트 스크립트에 넘기는 언어 (GuestLanguage.code). "ko" 면 번역 꾸러미가 더해진다
     * @return 바이트 (어림값)
     */
    public static long desktopDownload(String language) {
        return STAGE2_DOWNLOAD + WINE_DOWNLOAD + (language.equals("ko") ? TRANSLATIONS_DOWNLOAD : 0);
    }
}
