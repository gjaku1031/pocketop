package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import io.github.gjaku1031.pocketop.log.Masked;

/** 보고에서 무엇이 지워지는지 (#29, 결정 75). 값은 모두 지어낸 것이다 */
class RedactorTest {
    private final Redactor r = new Redactor(List.of("서재컴퓨터", "mybox", "Buds of Nobody", "", "PC", "root"));

    /** 앞의 줄을 가리면 뒤의 값이 남지 않는다 */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "토큰 github_pat_11ABCDEFG0123456789_abcdefghij 저장 | github_pat",
            "classic ghp_0123456789abcdefghijABCDEFGHIJ | 0123456789abc",
            "tskey-auth-kFAKE1CNTRL-fakefake | fakefake",
            "password=correct horse battery | battery",
            "{\"password\": \"hunter two\"} | two",
            "Authorization: Bearer abc.def | abc",
            "curl --token s3cr3t https://x | s3cr3t",
            "페어링 코드 048213 | 048213",
            "페어링 코드는 048213 | 048213",
            "adb pair 127.0.0.1:37123 048213 | 048213",
            "adb pair 127.0.0.1:37123 FAKE-CODE | FAKE-CODE",
            "pair phone.invalid:37123 one two | two",
            "넣은 값 048213 을 보냄 | 048213",
            "PIN 4821 | 4821",
            "pin: 4821 | 4821",
            "ro.serialno=R5CFAKE00X1 | R5CFAKE00X1",
            "기기 R5CFAKE00X1 device | R5CFAKE00X1",
            "mDNS adb-R5CFAKE00X1-aBcDeF._adb-tls-connect._tcp | CFAKE",
            "일련번호 ZX0000FAKE | ZX0000",
            "붙음 192.0.2.17:47989 | 192.0.2.17",
            "붙음 2001:db8::17 | 2001:db8",
            "붙음 2001:db8::5678%wlan0 | 5678",
            "http://build.example.com:8123/a?b=c | example",
            "ssh devbox.example.com 에 붙음 | devbox",
            "nas.local 찾음 | nas",
            "nobody@example.com | nobody",
            "someone@devbox: 거절 | someone",
            "전화 010-0000-1234 | 1234",
            "서재컴퓨터에 붙음 | 서재",
            "host MyBox up | MyBox",
            "ssh mybox.example.com 거절 | example",
            "nobody@mybox.corp.example.net: 거절 | corp",
            "블루투스 Buds of Nobody 연결 | Nobody",
            "열지 못함 /home/ubuntu/문서/지어낸 계약서.pdf | 계약서",
            "open '/storage/emulated/0/Download/지어낸 사진.jpg' | 사진",
            "open '/mnt/phone/Download/지어낸 사진.jpg' | 사진",
            "cat ~/secret notes.txt | notes",
            "키 받음 KEYCODE_A | KEYCODE_A",
            "keyCode 29, scanCode 30 | 29",
            "uuid 123e4567-e89b-12d3-a456-426614174000 | e89b",
            "cert 0123456789abcdef0123456789abcdef | abcdef",
            "key aB3dE6gH9jK2mN5pQ8sT1vW4yZ7 | aB3dE6",
            "-----BEGIN OPENSSH PRIVATE KEY----- | OPENSSH",
            "ssh-ed25519 AAAAfake nobody | AAAAfake",
            "java.io.IOException: 지어낸 글이 든 예외 | 지어낸",
            "org.json.JSONException: Value 지어낸글 of type | 지어낸글",
    })
    void 비밀과_개인_값은_남지_않는다(String line, String secret) {
        String out = r.clean(line);
        assertFalse(out.contains(secret), out);
    }

    @Test
    void MAC_주소는_지운다() {
        // 개인 정보 검사가 꼴로 잡지 않게 이어 만든다
        for (String sep : new String[]{":", "-"}) assertEquals("wifi <주소>", r.clean("wifi " + String.join(sep, "00", "00", "5E", "00", "53", "01")));
    }

    /** 진단에 쓰는 글은 그대로다 */
    @ParameterizedTest
    @ValueSource(strings = {
            "12-13 10:20:30.123  1234  1250 I PocketopPacesetter: 상태 APPLIED — 119.88Hz",
            "컴포지터 시작 2560x1440 120, 박자 off",
            "127.0.0.1 훑기 30000~40000 → 37123 (812ms)",
            "Setting up libqt6waylandclient6 (6.8.3-1ubuntu2) ...",
            "Get:1 http://ports.ubuntu.com/ubuntu-ports resolute/main arm64 Packages",
            "\tat io.github.gjaku1031.pocketop.PocketopActivity.onCreate(PocketopActivity.java:196)",
            "java.lang.NullPointerException: Attempt to invoke virtual method 'int android.view.Display.getDisplayId()' on a null object reference",
            "file:///usr/share/plasma/shells/org.kde.plasma.desktop/contents/views/Panel.qml:12: TypeError",
            "받음 base.tar 123456 B",
            "Pocketop 0.1.0-dev.498217+7d57d5c (build-498217, release)",
            "dequeueTime=1234567890123456 Vsync Time 12345678901234",
            "#00 pc 00000000000abcde  /data/app/lib/arm64/libwaylandcomp.so (std::terminate()+12)",
            "vendor.display.config@2.0::IDisplayConfig",
    })
    void 진단할_글은_그대로(String line) { assertEquals(line, r.clean(line)); }

    /** 기기의 종류만 말하는 이름까지 지우면 로그의 같은 말이 다 사라진다 */
    @Test
    void 짧거나_흔한_이름은_건너뛴다() {
        Redactor common = new Redactor(List.of("TV", "봄", "HDMI 화면", "Built-in Screen", "USB Keyboard", "Bluetooth 5.0 Mouse", "이어폰", "null"));
        String line = "HDMI 화면 TV, Built-in Screen, USB Keyboard, Bluetooth 5.0 Mouse, 이어폰, 봄, null";
        assertEquals(line, common.clean(line));
        Redactor own = new Redactor(List.of("FAKE TV", "지어낸 키보드", "Nobody's  Mouse"));
        assertEquals("<가림> 켬, <가림>를 뗌, <가림>", own.clean("fake tv 켬, 지어낸 키보드를 뗌, Nobody's Mouse"));
        assertEquals("<가림>", new Redactor(List.of("192.0.2.17")).clean("192.0.2.17"), "숫자뿐인 이름은 주소다");
    }

    /** 번호는 지어낸 것이다 */
    @Test
    void 화면_번호는_지우되_같은_화면인지는_보인다() {
        String a = "4600000000000000001", b = "4600000000000000002";
        String one = r.clean("Display " + a + " HWC layers:"), name = one.substring(8, one.indexOf('>') + 1);
        assertTrue(name.matches("<화면 [0-9a-f]{4}>"), one);
        for (String l : List.of("외부 화면: FAKE OLED (%s) · 120Hz", "VSyncState={displayId=%s, count=2}", "uniqueName local:%s, 켜짐", "Display %s: active"))
            assertEquals(l.formatted(name), new Redactor(List.of()).clean(l.formatted(a)), "다른 때에 가려도 이름이 같다");
        assertNotEquals(one, r.clean("Display " + b + " HWC layers:"));
        assertEquals(one, r.clean(one), "두 번 가려도 그대로다");
    }

    /** 컴포지터가 두른 창 제목 (cpp/pocketoppace/masked_title.c) */
    @Test
    void 창_제목은_지운다() {
        assertEquals("I DroidDeckWayland: [window] opened \"<가림>\" (kate) 800x600", r.clean("I DroidDeckWayland: [window] opened \"⟦지어낸 글.txt⟧\" (kate) 800x600"));
    }

    @Test
    void 예외의_errno_는_남는다() {
        assertEquals("java.io.FileNotFoundException: <가림> EACCES", r.clean("java.io.FileNotFoundException: /x/y: open failed: EACCES (Permission denied)"));
    }

    @Test
    void 두른_값은_잘린_줄에서도_지운다() {
        assertEquals("고름: <가림> 켬", r.clean("고름: " + Masked.of("지어낸 이어폰") + " 켬"));
        assertEquals("고름: <가림>", r.clean("고름: " + Masked.of("지어낸 이어폰").substring(0, 5)));
        assertEquals("<가림>", r.clean(Masked.of("앞⟧ 새는 글\n둘째 줄")));
    }

    /** 낱말의 처음에서만 찾는 지금 꼴의 기준: 어디서나 찾던 앞의 꼴 */
    private static final Pattern ANYWHERE = Pattern.compile(Redactor.SECRET_VALUE.pattern().replace("(?<![\\w.-])", ""));
    private static final String[] PIECES = {"password", "passphrase", "Token", "secret", "api_key", "access-key", "authorization", "cookie", "serialno", "android_id",
            "SSID", "psk", "pin", "spin", "otp", "pairing code", "auth_code", "한pin", "x.psk", " ", " ", "\t", "\n", "=", ":", ": ", " is ", "'", "\"", ".", "-", "_", "/", ",", "{", "}",
            "가나다", "비밀번호", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "192.0.2.17:47989", "2001:db8::17", "https://example.com/a?token=b&x=1", "nobody@example.com",
            "/home/ubuntu/문서/secret 글.txt", "~/a.pin", "048213", "abc", "$1", "\\"};

    @Test
    void 비밀_이름을_낱말의_처음에서만_찾아도_가리는_것은_같다() {
        assertNotEquals(ANYWHERE.pattern(), Redactor.SECRET_VALUE.pattern());
        Random random = new Random(72);
        int masked = 0;
        for (int i = 0; i < 100_000; i++) {
            StringBuilder b = new StringBuilder();
            for (int n = 1 + random.nextInt(12); n > 0; n--) b.append(random.nextInt(8) == 0 ? String.valueOf((char) (32 + random.nextInt(95))) : PIECES[random.nextInt(PIECES.length)]);
            String line = b.toString(), was = ANYWHERE.matcher(line).replaceAll("$1<>");
            assertEquals(was, Redactor.SECRET_VALUE.matcher(line).replaceAll("$1<>"), line);
            if (!was.equals(line)) masked++;
        }
        assertTrue(masked > 10_000, "가려진 줄이 넉넉해야 견준 것이다: " + masked);
    }

    /** 앞의 꼴은 글자마다 낱말 끝까지 다시 훑어 이 길이면 몇 초가 걸렸다 */
    @Test
    void 긴_한_낱말도_금방_끝난다() {
        String word = "a".repeat(40_000);
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> assertFalse(Redactor.SECRET_VALUE.matcher(word).find()));
        assertEquals("a".repeat(4_000) + "token=<가림>", r.clean("a".repeat(4_000) + "token=지어낸값"));
    }
}
