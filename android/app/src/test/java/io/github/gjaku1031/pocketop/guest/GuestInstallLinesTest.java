package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

/**
 * 설치 스크립트의 두 언어 줄 (기획서 결정 128): 같은 일이라도 터미널로 나가는 줄은 영어, 폰의 설치 화면에 보이는 줄은 폰의 언어.
 * 스크립트는 앱이 한국어로 돌리면 {@code 한국어 U+001F 영어} 한 줄을 내고, 꺼내는 스레드가 쪽을 고른다.
 */
class GuestInstallLinesTest {
    @Test void 화면은_폰의_언어_터미널은_영어() {
        String line = "1/4 필요한 패키지 설치" + GuestInstall.SEP + "1/4 Installing the packages Wine needs";
        assertEquals("1/4 필요한 패키지 설치", GuestInstall.shown(line));
        assertEquals("1/4 Installing the packages Wine needs", Texts.inTerminal(() -> GuestInstall.shown(line)));
        assertEquals("1/4 필요한 패키지 설치", Texts.inTerminal(() -> Texts.onPhone(() -> GuestInstall.shown(line))), "터미널 안에서 폰 화면 글을 만들 때");
    }

    @Test void 한_언어_줄은_어디서나_그대로() {
        String apt = "Reading package lists...";
        assertEquals(apt, GuestInstall.shown(apt));
        assertEquals(apt, Texts.inTerminal(() -> GuestInstall.shown(apt)));
    }
}
