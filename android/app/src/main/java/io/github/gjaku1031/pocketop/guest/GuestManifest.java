package io.github.gjaku1031.pocketop.guest;

/**
 * 게스트를 만들 때 받는 것들의 고정값: 주소·크기·sha256 (ADR-0024).
 * 폰은 받은 파일의 sha256 이 여기 값과 같을 때만 쓴다. 값을 바꾸는 것 = 새 판을 내는 것이고, 새로 설치하는 사람에게만 닿는다
 * (이미 깐 사람은 apt 로 따라간다).
 * base 값을 바꿀 땐 tools/rootfs/verify-base.sh 로 Canonical 서명을 확인한다 (이 파일의 BASE_* 줄을 읽는다 — 줄 모양을 지킬 것).
 */
public final class GuestManifest {
    private GuestManifest() { }

    /** 받을 파일 하나 */
    public static final class Pin {
        public final String name, url, sha256;
        public final long size;
        /**
         * 고정값 하나.
         *
         * @param name   받은 파일 이름의 앞 ({@code Fetch.file})
         * @param url    받을 주소
         * @param sha256 내용의 sha256 (소문자 16진)
         * @param size   바이트
         */
        public Pin(String name, String url, String sha256, long size) { this.name = name; this.url = url; this.sha256 = sha256; this.size = size; }
    }

    // 1단계: Canonical 공식 Ubuntu base (cdimage.ubuntu.com, SHA256SUMS.gpg 서명 확인: 2026-11-30)
    static final String BASE_ID = "ubuntu-base-26.04.1";
    static final String BASE_URL = "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/ubuntu-base-26.04.1-base-arm64.tar.gz";
    static final String BASE_SHA256 = "5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd";
    static final long BASE_SIZE = 35092106L;
    public static final Pin BASE = new Pin(BASE_ID, BASE_URL, BASE_SHA256, BASE_SIZE);

    /** 2단계: DroidDeck 의 KDE Plasma 데스크탑 팩 (Droid-Deck/DroidDeck-Components 릴리스, GPL-3.0 + 우분투 패키지) */
    public static final Pin DESKTOP = new Pin("ubuntu-r1-rc7-desktop",
            "https://github.com/Droid-Deck/DroidDeck-Components/releases/download/ubuntu-r1-rc7/ubuntu-r1-rc7-desktop.tar.zst",
            "9bdfdb31ff85b271822b288ec51f938c2d81d9bf029b7ed8ce67f7e725eeff7c", 874608891L);

    /**
     * 2단계: 게스트 Vulkan 드라이버 DD-Turnip (Droid-Deck/Drivers 릴리스, zip 안의 linux/libvulkan_freedreno.so 만 쓴다, ADR-0006).
     * 값을 바꾸면 tools/ci/turnip-pin-check.py 가 CI 에서 받아 크기·sha256·zip 안 경로를 본다 (아래 세 줄의 모양을 지킬 것)
     */
    public static final Pin TURNIP = new Pin("DD-Turnip-v1.8.0",
            "https://github.com/Droid-Deck/Drivers/releases/download/DD-Turnip-v1.8.0/DD-Turnip-v1.8.0.zip",
            "5ce0da5e1e542d17bb58b8f033abd6f012c64c08d931f345e3bcfe8c5ba832c3", 5943840L);

    /** 1단계가 받는 양 (base 35 MB + apt 로 채우는 것). 모바일 데이터면 시작 전에 보이고 묻는다 */
    public static final long STAGE1_DOWNLOAD = 100L << 20;
    /** 1단계에 필요한 빈 공간 (받는 것 약 90 MB + 설치 뒤 약 350 MB, 여유 포함) */
    public static final long STAGE1_FREE = 700L << 20;
    /** 2단계가 받는 양 (팩 0.9 GB + apt 로 채우는 것). 한국어면 번역이 더 있다: {@link #desktopDownload} */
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
