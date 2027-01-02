package io.github.gjaku1031.pocketop.guest;

/** 우분투가 어디까지 설치됐는지. 읽는 것은 {@link Guest#state} 다 */
public final class GuestState {
    /** 실행할 수 있는 rootfs 가 있다 (훅·ld.so·bash) */
    public final boolean installed;
    /** 앱이 만든 rootfs 의 base 판 이름. 예전에 손으로 넣은 rootfs 면 null */
    public final String base;
    /** 적용된 게스트 판. 한 번도 안 돌았으면 0 */
    public final int rev;
    /** 이 APK 가 바라는 게스트 판. 모르면 0 */
    public final int wantedRev;
    /** 데스크탑이 끝까지 설치됐으면 보여 줄 한 줄, 아니면 null */
    public final String desktop;
    /** 데스크탑 팩이 풀려 있다 (마무리가 끝났는지는 {@link #desktop}) */
    public final boolean desktopUnpacked;
    /** 데스크탑을 지울 수 있다: 깔 때 적은 패키지 목록이 있다 (pocketop-desktop-remove). 이 목록을 적기 전에 깐 데스크탑에는 없다 */
    public final boolean desktopRemovable;
    /** 우분투가 없다 */
    public static final GuestState NONE = new GuestState(false, null, 0, 0, null, false, false);

    /**
     * 알아낸 것으로 만든다. 뜻은 이름이 같은 필드에 있다.
     *
     * @param installed        {@link #installed}
     * @param base             {@link #base}
     * @param rev              {@link #rev}
     * @param wantedRev        {@link #wantedRev}
     * @param desktop          {@link #desktop}
     * @param desktopUnpacked  {@link #desktopUnpacked}
     * @param desktopRemovable {@link #desktopRemovable}
     */
    public GuestState(boolean installed, String base, int rev, int wantedRev, String desktop, boolean desktopUnpacked, boolean desktopRemovable) {
        this.installed = installed;
        this.base = base;
        this.rev = rev;
        this.wantedRev = wantedRev;
        this.desktop = desktop;
        this.desktopUnpacked = desktopUnpacked;
        this.desktopRemovable = desktopRemovable;
    }

    /**
     * 지금의 상태 ({@link Guest#state}).
     *
     * @return 읽은 상태
     */
    public static GuestState read() { return Guest.get().state(); }

    /**
     * 1단계가 끝났는지: 터미널을 쓸 수 있다. 예전에 손으로 넣은 rootfs 는 판 기록이 없어도 끝난 것으로 본다.
     *
     * @return 끝났으면 true
     */
    public boolean stage1Done() { return installed && (base == null || rev > 0); }

    /**
     * 1단계를 하다 끊겼는지 (base 는 풀렸는데 pocketop-guest-setup 이 끝나지 않음).
     *
     * @return 끊겼으면 true
     */
    public boolean stage1Interrupted() { return installed && base != null && rev == 0; }

    /**
     * APK 가 새 게스트 판을 들고 왔는지: 그러면 '우분투 갱신'으로 pocketop-guest-setup 을 다시 돌릴 때다.
     *
     * @return 1단계가 끝났고 APK 의 판이 깔린 판보다 높으면 true
     */
    public boolean refreshNeeded() { return stage1Done() && wantedRev > rev; }

    /**
     * 데스크탑 타일로 띄울 수 있다. 앱이 만든 rootfs 는 마무리까지 끝나야 하고, 예전에 손으로 넣은 rootfs 는
     * 표시 파일이 없을 수도 있어 데스크탑이 풀려 있기만 하면 된다 (쓰던 사람의 타일을 막지 않는다)
     *
     * @return 띄울 수 있으면 true
     */
    public boolean desktopUsable() { return installed && desktopUnpacked && (base == null || desktop != null); }

    /**
     * 데스크탑 팩을 풀다가, 또는 마무리하다 끊겼는지.
     *
     * @return 끊겼으면 true
     */
    public boolean desktopInterrupted() { return installed && desktopUnpacked && desktop == null; }
}
