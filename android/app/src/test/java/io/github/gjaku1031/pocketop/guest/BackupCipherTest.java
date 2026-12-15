package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Random;

/** Pocketop 백업 파일의 비밀번호 암호화: 조각마다 AES-GCM, 잘림·바꿔치기·틀린 비밀번호를 거른다 (#231) */
class BackupCipherTest {
    /** 시험은 빨리: 반복 수·조각 크기를 작게 (운영은 BackupCipher.ITERATIONS·CHUNK) */
    static final int FAST = 1000, SMALL = 64;

    static byte[] data(int n) {
        byte[] b = new byte[n];
        new Random(n).nextBytes(b);
        return b;
    }

    static byte[] encrypt(byte[] plain, String password) throws IOException {
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        try (OutputStream out = BackupCipher.encrypt(file, password.toCharArray(), FAST, SMALL)) {
            // 쓰는 크기를 일부러 들쭉날쭉하게: 조각 경계와 어긋나게 들어와도 같아야 한다
            int off = 0, step = 1;
            while (off < plain.length) {
                int n = Math.min(step, plain.length - off);
                out.write(plain, off, n);
                off += n;
                step = step * 3 % 97 + 1;
            }
        }
        return file.toByteArray();
    }

    static byte[] decrypt(byte[] file, String password) throws IOException {
        try (InputStream in = BackupCipher.decrypt(new ByteArrayInputStream(file), password.toCharArray())) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[37];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    @Test
    void 같은_비밀번호면_그대로_돌아온다_조각_경계_앞뒤_크기_모두() throws IOException {
        for (int n : new int[] {0, 1, SMALL - 1, SMALL, SMALL + 1, SMALL * 5, SMALL * 5 + 17}) {
            byte[] plain = data(n);
            assertArrayEquals(plain, decrypt(encrypt(plain, "correct horse"), "correct horse"), n + " 바이트");
        }
    }

    @Test
    void 이름을_바꾸기_전의_머리로_만든_백업도_풀린다() throws IOException {
        byte[] plain = data(SMALL * 2 + 3);
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        try (OutputStream out = BackupCipher.encrypt(file, "pw".toCharArray(), FAST, SMALL, BackupCipher.OLD_MAGIC)) {
            out.write(plain);
        }
        assertTrue(BackupCipher.isEncrypted(file.toByteArray()));
        assertArrayEquals(plain, decrypt(file.toByteArray(), "pw"));
    }

    @Test
    void 파일_머리로_암호화된_백업인지_안다() throws IOException {
        assertTrue(BackupCipher.isEncrypted(encrypt(data(10), "pw")));
        byte[] gzip = {(byte) 0x1f, (byte) 0x8b, 8, 0, 0, 0, 0, 0};
        assertFalse(BackupCipher.isEncrypted(gzip), "예전 우분투 백업(tar.gz)은 암호화가 아니다");
        assertFalse(BackupCipher.isEncrypted(new byte[3]));
    }

    @Test
    void 평문이_파일에_그대로_남지_않는다() throws IOException {
        byte[] plain = "ssh-ed25519 AAAA 비밀 키 내용".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] file = encrypt(plain, "pw");
        assertEquals(-1, indexOf(file, Arrays.copyOf(plain, 11)));
    }

    @Test
    void 같은_내용도_파일마다_다르게_암호화된다_salt() throws IOException {
        byte[] plain = data(100);
        assertFalse(Arrays.equals(encrypt(plain, "pw"), encrypt(plain, "pw")));
    }

    @Test
    void 비밀번호가_틀리면_첫_조각에서_바로_실패() throws IOException {
        byte[] file = encrypt(data(SMALL * 50), "right");
        IOException e = assertThrows(IOException.class, () -> {
            try (InputStream in = BackupCipher.decrypt(new ByteArrayInputStream(file), "wrong".toCharArray())) { in.read(); }
        });
        assertEquals(Texts.get(BackupCipher.WRONG_PASSWORD), e.getMessage());
    }

    @Test
    void 조각_경계에서_잘린_파일은_끝에서_실패한다() throws IOException {
        byte[] file = encrypt(data(SMALL * 3), "pw");
        int header = BackupCipher.HEADER;
        int chunk = SMALL + BackupCipher.TAG;
        // 마지막(빈) 조각을 통째로 떼면 앞 조각들은 모두 정상이라 끝에서만 알 수 있다
        byte[] cut = Arrays.copyOf(file, header + chunk * 3);
        IOException e = assertThrows(IOException.class, () -> decrypt(cut, "pw"));
        assertEquals(Texts.get(BackupCipher.DAMAGED), e.getMessage());
        // 조각 중간에서 잘려도
        assertThrows(IOException.class, () -> decrypt(Arrays.copyOf(file, file.length - 5), "pw"));
    }

    @Test
    void 한_바이트만_바뀌어도_실패() throws IOException {
        byte[] file = encrypt(data(SMALL * 3), "pw");
        for (int at : new int[] {BackupCipher.HEADER + 3, file.length - 1, 12 /* 머리의 반복 수 */}) {
            byte[] bad = file.clone();
            bad[at] ^= 1;
            assertThrows(IOException.class, () -> decrypt(bad, "pw"), at + " 번째 바이트");
        }
    }

    @Test
    void 조각_순서를_바꾸면_실패() throws IOException {
        byte[] file = encrypt(data(SMALL * 3), "pw");
        int h = BackupCipher.HEADER, c = SMALL + BackupCipher.TAG;
        byte[] swapped = file.clone();
        System.arraycopy(file, h, swapped, h + c, c);
        System.arraycopy(file, h + c, swapped, h, c);
        assertThrows(IOException.class, () -> decrypt(swapped, "pw"));
    }

    @Test
    void 머리의_값이_이상하면_풀기_전에_거절() {
        // 반복 수 0, 조각 크기 거대 같은 값은 파일을 만든 쪽이 정할 수 없게 (시간·메모리 폭탄)
        byte[] bad = new byte[BackupCipher.HEADER + 40];
        System.arraycopy(BackupCipher.MAGIC, 0, bad, 0, BackupCipher.MAGIC.length);
        bad[8] = 1;
        IOException e = assertThrows(IOException.class, () -> decrypt(bad, "pw"));
        assertEquals(Texts.get(BackupCipher.DAMAGED), e.getMessage());
    }

    @Test
    void 열쇠는_표준_PBKDF2_HMAC_SHA256_과_같다() throws Exception {
        // 안드로이드의 SecretKeyFactory PBKDF2 는 Java 구현(BC)이라 느려 직접 Mac 으로 돌린다 (#231 실기). 값은 JDK 표준 구현과 같아야 한다
        byte[] salt = "0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        for (String pw : new String[] {"testpass123", "한글 비밀번호 ✓"}) {
            byte[] want = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(new javax.crypto.spec.PBEKeySpec(pw.toCharArray(), salt, 1234, 256)).getEncoded();
            assertArrayEquals(want, BackupCipher.pbkdf2(pw.toCharArray(), salt, 1234), pw);
        }
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }
}
