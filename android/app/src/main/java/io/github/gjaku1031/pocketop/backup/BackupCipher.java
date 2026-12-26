package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pocketop 백업 파일의 비밀번호 암호화. 백업에는 ssh 키·문라이트 클라이언트 키가 들어 있어 늘 암호화한다.
 * <pre>
 * 머리 (33바이트, 모든 조각의 AAD): "POCKETOP" | kdf 1(PBKDF2-HMAC-SHA256) | 반복 수 int | salt 16 | 조각 크기 int
 * 조각: AES-256-GCM(평문 조각) + 태그 16. nonce = 조각 번호 long | 0 0 0 | 마지막이면 1
 * </pre>
 * 왜 조각으로: 우분투가 몇 GB 라 GCM 한 번이면 푸는 쪽이 태그를 볼 때까지 전부 메모리에 쥔다 (Conscrypt).
 * 조각마다 확인한 것만 내보내고, 번호·마지막 표시가 nonce 에 있어 순서 바꾸기·잘라 내기를 거른다
 * (age·Tink 의 STREAM 과 같은 방식). 마지막 조각은 늘 조각 크기보다 짧다 (꽉 차면 다음에 빈 조각을 하나 더 쓴다).
 * 열쇠는 파일마다 다른 salt 로 만들어 같은 nonce 가 두 열쇠에 쓰이지 않는다.
 */
public final class BackupCipher {
    static final byte[] MAGIC = "POCKETOP".getBytes(StandardCharsets.US_ASCII);
    /** 이름을 바꾸기 전(앱 0.5.3 이하)의 백업 머리. 그 백업은 읽지 않는다: 알아보고 그렇다고 알리기만 한다 (ADR-0068) */
    static final byte[] OLD_MAGIC = "DECKBK01".getBytes(StandardCharsets.US_ASCII);
    static final int HEADER = 8 + 1 + 4 + 16 + 4;
    static final int TAG = 16;
    private static final byte KDF_PBKDF2_SHA256 = 1;
    /** OWASP 2023 권고값. S24U 에서 1초 안 */
    static final int ITERATIONS = 600_000;
    static final int CHUNK = 1 << 20;
    /** 파일 머리는 남이 만든 값일 수 있다: 시간·메모리를 터무니없이 쓰게 하는 값은 거절 */
    private static final int MIN_ITERATIONS = 1000, MAX_ITERATIONS = 10_000_000, MIN_CHUNK = 16, MAX_CHUNK = 16 << 20;

    /** 실패 글의 번호 */
    static final int WRONG_PASSWORD = R.string.backup_wrong_password, DAMAGED = R.string.backup_damaged;

    private BackupCipher() { }

    /**
     * 파일 첫 바이트들이 암호화된 Pocketop 백업인지 (예전 우분투 백업은 tar.gz: 1f 8b).
     *
     * @param head 파일의 첫 바이트들 (8 바이트보다 짧으면 false)
     * @return 머리가 "POCKETOP" 이면 true
     */
    public static boolean isEncrypted(byte[] head) {
        return head.length >= MAGIC.length && Arrays.equals(Arrays.copyOf(head, MAGIC.length), MAGIC);
    }

    /** 파일 첫 바이트들이 이름을 바꾸기 전(0.5.3 이하)의 백업인지: 읽지 못한다고 바로 알린다 */
    static boolean isBeforeRename(byte[] head) {
        return head.length >= OLD_MAGIC.length && Arrays.equals(Arrays.copyOf(head, OLD_MAGIC.length), OLD_MAGIC);
    }

    /**
     * 암호화해 쓰는 스트림을 연다: 머리를 곧바로 쓰고, 평문은 1 MiB 조각마다 봉한다. 닫으면 마지막 조각을 쓰고 out 도 닫는다.
     * 열쇠를 만드는 데(PBKDF2 60만 번) 1초쯤 걸린다.
     *
     * @param out      암호문을 받을 곳
     * @param password 비밀번호 (지우는 것은 부르는 쪽)
     * @return 평문을 쓸 스트림
     * @throws IOException 머리를 쓰지 못했거나 열쇠를 만들지 못했다
     */
    public static OutputStream encrypt(OutputStream out, char[] password) throws IOException {
        return encrypt(out, password, ITERATIONS, CHUNK);
    }

    /** 시험은 반복 수·조각을 작게 준다. 닫으면 마지막 조각을 쓰고 out 도 닫는다 */
    static OutputStream encrypt(OutputStream out, char[] password, int iterations, int chunk) throws IOException {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] header = ByteBuffer.allocate(HEADER).put(MAGIC).put(KDF_PBKDF2_SHA256).putInt(iterations).put(salt).putInt(chunk).array();
        SecretKeySpec key = derive(password, salt, iterations);
        out.write(header);
        return new Sealer(out, key, header, chunk);
    }

    /**
     * 머리를 읽고 열쇠를 만들어 푸는 스트림을 연다. 조각마다 태그를 확인한 것만 내보낸다.
     *
     * @param in       암호문 (머리부터)
     * @param password 비밀번호 (지우는 것은 부르는 쪽)
     * @return 평문을 읽을 스트림. 비밀번호가 틀리면 첫 read 에서 {@link #WRONG_PASSWORD} 의 {@link ShownFailure}
     * @throws IOException 머리가 짧거나 맞지 않거나 값이 터무니없다 ({@link #DAMAGED} 등)
     */
    public static InputStream decrypt(InputStream in, char[] password) throws IOException {
        byte[] header = new byte[HEADER];
        if (readUpTo(in, header, 0, HEADER) != HEADER) throw new ShownFailure(() -> Texts.get(DAMAGED));
        ByteBuffer h = ByteBuffer.wrap(header);
        byte[] magic = new byte[MAGIC.length];
        h.get(magic);
        if (!Arrays.equals(magic, MAGIC)) throw new ShownFailure(() -> Texts.get(WRONG_PASSWORD));
        byte kdf = h.get();
        int iterations = h.getInt();
        byte[] salt = new byte[16];
        h.get(salt);
        int chunk = h.getInt();
        if (kdf != KDF_PBKDF2_SHA256 || iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS || chunk < MIN_CHUNK || chunk > MAX_CHUNK)
            throw new ShownFailure(() -> Texts.get(DAMAGED));
        return new Opener(in, derive(password, salt, iterations), header, chunk);
    }

    private static SecretKeySpec derive(char[] password, byte[] salt, int iterations) throws IOException {
        byte[] k = pbkdf2(password, salt, iterations);
        SecretKeySpec key = new SecretKeySpec(k, "AES");
        Arrays.fill(k, (byte) 0);
        return key;
    }

    /**
     * PBKDF2-HMAC-SHA256, 32바이트 (RFC 8018, 비밀번호는 UTF-8). SecretKeyFactory 를 쓰지 않는 까닭: 안드로이드의 PBKDF2WithHmacSHA256 은
     * Java 구현(BC)이라 60만 번이 오래 걸릴 수 있다 (실기에서 내보내기가 '열쇠를 만드는 중' 에서 멈춘 것처럼 보였다).
     * Mac("HmacSHA256")은 Conscrypt(BoringSSL)라 빠르다. 값은 표준 구현과 같다 (BackupCipherTest).
     */
    static byte[] pbkdf2(char[] password, byte[] salt, int iterations) throws IOException {
        java.nio.ByteBuffer pw = StandardCharsets.UTF_8.encode(java.nio.CharBuffer.wrap(password));
        byte[] p = new byte[pw.remaining()];
        pw.get(p);
        if (p.length == 0) throw new ShownFailure(() -> Texts.get(R.string.backup_empty_password));
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(p, "HmacSHA256"));
            mac.update(salt);
            mac.update(new byte[] {0, 0, 0, 1});   // 블록 번호 1 (32바이트면 한 블록)
            byte[] u = mac.doFinal();
            byte[] t = u.clone();
            for (int i = 1; i < iterations; i++) {
                mac.update(u);
                mac.doFinal(u, 0);
                for (int j = 0; j < t.length; j++) t[j] ^= u[j];
            }
            Arrays.fill(u, (byte) 0);
            return t;
        } catch (GeneralSecurityException e) {
            throw new IOException("암호 열쇠를 만들지 못함", e);
        } finally {
            Arrays.fill(p, (byte) 0);
        }
    }

    static byte[] nonce(long index, boolean last) {
        return ByteBuffer.allocate(12).putLong(index).put(new byte[3]).put((byte) (last ? 1 : 0)).array();
    }

    private static Cipher cipher(int mode, SecretKeySpec key, byte[] header, long index, boolean last) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(TAG * 8, nonce(index, last)));
        c.updateAAD(header);
        return c;
    }

    /** 다 차거나 EOF 까지 읽은 바이트 수 */
    private static int readUpTo(InputStream in, byte[] b, int off, int len) throws IOException {
        int got = 0;
        while (got < len) {
            int n = in.read(b, off + got, len - got);
            if (n < 0) break;
            got += n;
        }
        return got;
    }

    private static final class Sealer extends FilterOutputStream {
        private final SecretKeySpec key;
        private final byte[] header, buf;
        private int n;
        private long index;
        private boolean closed;

        Sealer(OutputStream out, SecretKeySpec key, byte[] header, int chunk) {
            super(out);
            this.key = key;
            this.header = header;
            this.buf = new byte[chunk];
        }

        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            if (closed) throw new IOException("닫힌 백업 파일");
            while (len > 0) {
                int k = Math.min(len, buf.length - n);
                System.arraycopy(b, off, buf, n, k);
                n += k; off += k; len -= k;
                if (n == buf.length) seal(false);
            }
        }

        private void seal(boolean last) throws IOException {
            try {
                out.write(cipher(Cipher.ENCRYPT_MODE, key, header, index++, last).doFinal(buf, 0, n));
            } catch (GeneralSecurityException e) {
                throw new IOException("암호화 실패", e);
            }
            n = 0;
        }

        /** 조각을 쓰기 전엔 내려보낼 게 없다 (flush 가 짧은 조각을 만들면 안 된다) */
        @Override public void flush() throws IOException { out.flush(); }

        @Override public void close() throws IOException {
            if (closed) return;
            closed = true;
            try { seal(true); out.flush(); } finally { out.close(); }
        }
    }

    private static final class Opener extends InputStream {
        private final InputStream in;
        private final SecretKeySpec key;
        private final byte[] header, sealed;
        private byte[] plain = new byte[0];
        private int pos;
        private long index;
        private boolean done;

        Opener(InputStream in, SecretKeySpec key, byte[] header, int chunk) {
            this.in = in;
            this.key = key;
            this.header = header;
            this.sealed = new byte[chunk + TAG];
        }

        /** 다음 조각을 풀어 plain 에. 끝이면 false */
        private boolean next() throws IOException {
            if (done) return false;
            int got = readUpTo(in, sealed, 0, sealed.length);
            // 꽉 찬 조각만 중간 조각이다. 그보다 짧으면 마지막 (태그도 안 되는 길이면 잘린 것)
            boolean last = got < sealed.length;
            if (got < TAG) throw new ShownFailure(() -> Texts.get(DAMAGED));
            try {
                plain = cipher(Cipher.DECRYPT_MODE, key, header, index, last).doFinal(sealed, 0, got);
            } catch (GeneralSecurityException e) {
                throw new ShownFailure(() -> Texts.get(index == 0 ? WRONG_PASSWORD : DAMAGED), e);
            }
            index++;
            pos = 0;
            if (last) {
                done = true;
                if (in.read() >= 0) throw new ShownFailure(() -> Texts.get(DAMAGED));   // 마지막 조각 뒤에 덧붙은 것
            }
            return true;
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (pos == plain.length) if (!next()) return -1;
            int k = Math.min(len, plain.length - pos);
            System.arraycopy(plain, pos, b, off, k);
            pos += k;
            return k;
        }

        @Override public void close() throws IOException { in.close(); }
    }
}
