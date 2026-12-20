package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class GuestManifestTest {
    @Test public void 번역은_한국어일_때만_더_받는다() {
        assertEquals(GuestManifest.STAGE2_DOWNLOAD + GuestManifest.WINE_DOWNLOAD, GuestManifest.desktopDownload("en"), "Wine 은 데스크탑의 일부다");
        assertEquals(GuestManifest.STAGE2_DOWNLOAD + GuestManifest.WINE_DOWNLOAD + GuestManifest.TRANSLATIONS_DOWNLOAD, GuestManifest.desktopDownload("ko"));
    }
}
