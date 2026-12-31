package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 게스트가 어디까지 설치됐는지, rootfs 에 남긴 표시 파일로 읽는다 (ADR-0024). 앱이 죽었다 켜져도 디스크가 답이다.
 * <pre>
 * var/lib/pocketop/base               앱이 공식 base 로 만든 rootfs 면 그 판 이름 (없으면 예전에 손으로 넣은 rootfs)
 * var/lib/pocketop/guest-rev          pocketop-guest-setup 이 끝까지 돈 게스트 판
 * usr/local/share/pocketop/guest-rev  이 APK 가 바라는 게스트 판 (GuestFiles 가 넣는다)
 * var/lib/pocketop/desktop-installed  pocketop-desktop-install 이 끝까지 돈 표시: 줄마다 pack=·kde=·kwin=·mesa= (예전 것은 팩 이름이나 날짜 한 줄)
 * var/lib/pocketop/wine-installed     pocketop-wine-install 이 끝까지 돈 표시 (깔린 Hangover 의 판). pocketop-wine-remove 가 먼저 지운다
 * var/lib/pocketop/wine-fex           pocketop-wine-install 이 적는 x86 번역기: "fex-emu-wine 판" | "hangover 판" (공식 FEX 를 받지 못해 Hangover 의 것으로 둠)
 * </pre>
 */
public final class GuestState {
    /** 실행할 수 있는 rootfs 가 있다 (훅·ld.so·bash) */
    public final boolean installed;
    /** 앱이 만든 rootfs 의 base 판 이름. 예전에 손으로 넣은 rootfs 면 null */
    public final String base;
    /** 적용된 게스트 판. 한 번도 안 돌았으면 0 */
    public final int rev;
    /** 이 APK 가 바라는 게스트 판. 모르면 0 */
    public final int wantedRev;
    /**
     * 데스크탑이 끝까지 설치됐으면 보여 줄 한 줄, 아니면 null. 이미 깐 게스트에 새 판 팩으로 다시 설치하면 KDE 는 처음 판에
     * 머물고 Mesa 와 새 패키지만 바뀐다 (ADR-0024): 그때는 "ubuntu-r1-rc9-desktop (KDE ubuntu-r1-rc7-desktop 그대로, KWin …, Mesa …)".
     * 예전 표시(팩 이름 또는 날짜 한 줄)는 그대로
     */
    public final String desktop;
    /** 데스크탑 팩이 풀려 있다 (마무리가 끝났는지는 {@link #desktop}) */
    public final boolean desktopUnpacked;
    /** 데스크탑을 지울 수 있다: 깔 때 적은 패키지 목록이 있다 (pocketop-desktop-remove). 이 목록을 적기 전에 깐 데스크탑에는 없다 */
    public final boolean desktopRemovable;
    /** Wine 이 다 깔렸다 (pocketop-wine-install 이 끝까지 돈 표시). Wine 은 데스크탑의 일부다: 켜고 끄는 스위치는 없다 */
    public final boolean wine;
    /** 어느 x86 번역기로 도나: "fex-emu-wine 판" | "hangover 판". 적힌 것이 없으면 null (Wine 이 꺼졌거나 이 표시 전에 켬) */
    public final String wineFex;

    /** 우분투가 없다 */
    public static final GuestState NONE = new GuestState(false, null, 0, 0, null, false, false, false, null);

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
     * @param wine             {@link #wine}
     * @param wineFex          {@link #wineFex}
     */
    public GuestState(boolean installed, String base, int rev, int wantedRev, String desktop, boolean desktopUnpacked, boolean desktopRemovable,
                      boolean wine, String wineFex) {
        this.installed = installed;
        this.base = base;
        this.rev = rev;
        this.wantedRev = wantedRev;
        this.desktop = desktop;
        this.desktopUnpacked = desktopUnpacked;
        this.desktopRemovable = desktopRemovable;
        this.wine = wine;
        this.wineFex = wineFex;
    }

    /**
     * Hangover 가 지금 깔려 있다 (dpkg 상태의 "… ok installed", apt-mark hold 한 것도). 앱의 스위치로 켰으면 {@link #wine} 과 같고, 0.5.5 의 확장(wine·kakaotalk)이 깔았으면 이것만 참이다:
     * 그런 폰도 Windows 프로그램 준비가 감싸개·FEX·글꼴을 마저 깔고 앱의 표시를 적는다 (12-20 S24U).
     * {@code info/*.list} 파일은 지운 뒤에도 남을 수 있어(conffiles) 상태 파일을 본다. 수 MB 를 흘려 읽으므로 뒷 스레드에서
     * @param root 게스트 rootfs
     * @return 깔려 있다
     */
    public static boolean hangoverInstalled(File root) {
        return DpkgStatus.installed(new File(root, "var/lib/dpkg/status"), "hangover-wine");
    }

    /**
     * 지금의 상태 ({@link Guest#state}).
     *
     * @return 읽은 상태
     */
    public static GuestState read() { return Guest.get().state(); }

    /**
     * rootfs 의 설치 표시 파일들을 읽는다 (디스크를 읽는다).
     *
     * @param root      rootfs
     * @param installed 실행할 수 있는 rootfs 인지
     * @return 읽은 상태
     */
    static GuestState read(File root, boolean installed) {
        return new GuestState(installed, read(new File(root, "var/lib/pocketop/base")),
                number(read(new File(root, "var/lib/pocketop/guest-rev"))),
                number(read(new File(root, "usr/local/share/pocketop/guest-rev"))),
                desktopLine(read(new File(root, "var/lib/pocketop/desktop-installed"))),
                new File(root, "usr/bin/startplasma-wayland").isFile(),
                new File(root, "var/lib/pocketop/desktop-packages").isFile(),
                new File(root, "var/lib/pocketop/wine-installed").isFile(),
                read(new File(root, "var/lib/pocketop/wine-fex")));
    }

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
     * 2단계(데스크탑)가 끝까지 됐는지: 팩이 풀렸고 마무리 표시가 있다.
     *
     * @return 됐으면 true
     */
    public boolean desktopDone() { return installed && desktop != null && desktopUnpacked; }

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

    /** desktop-installed 의 내용 → 보여 줄 한 줄 */
    static String desktopLine(String mark) {
        if (mark == null || !mark.contains("=")) return mark;
        String pack = null, kde = null, kwin = null, mesa = null;
        for (String l : mark.split("\n")) {
            int i = l.indexOf('=');
            if (i < 0) continue;
            String k = l.substring(0, i).trim(), v = l.substring(i + 1).trim();
            if (v.isEmpty()) continue;
            switch (k) {
                case "pack": pack = v; break;
                case "kde": kde = v; break;
                case "kwin": kwin = v; break;
                case "mesa": mesa = v; break;
                default: break;
            }
        }
        if (pack == null) return mark;
        StringBuilder sb = new StringBuilder(pack).append(" (");
        if (kde != null && !kde.equals(pack)) sb.append(Texts.get(R.string.install_kde_kept, kde));
        if (kwin != null) sb.append("KWin ").append(kwin.replaceFirst("^\\d+:", "").replaceFirst("-.*$", "")).append(", ");
        sb.append("Mesa ").append(mesa == null ? "?" : mesa).append(')');
        return sb.toString();
    }

    private static String read(File f) {
        try {
            if (!f.isFile()) return null;
            String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        } catch (IOException e) {
            return null;
        }
    }

    private static int number(String s) {
        try {
            return s == null ? 0 : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
