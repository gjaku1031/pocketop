package io.github.gjaku1031.pocketop.net;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 폰의 VPN 에 따른 우분투의 길 */
class WayTest {
    @Test void VPN_이_없거나_우리_앱이_빠져_있으면_바로_나간다() { assertEquals(Way.DIRECT, Way.of(false, false, false, false)); }

    @Test void 안드로이드가_우리_앱을_막으면_아무_데도_나가지_않는다() {
        assertEquals(Way.NONE, Way.of(false, true, false, false));
        assertEquals(Way.NONE, Way.of(true, true, true, true));
    }

    @Test void VPN_이_켜져_있으면_나갈_수_있는_쪽만_앱이_연다() {
        assertEquals(new Way("app", true, false), Way.of(true, false, true, false));
        assertEquals(new Way("app", false, true), Way.of(true, false, false, true));
    }
}
