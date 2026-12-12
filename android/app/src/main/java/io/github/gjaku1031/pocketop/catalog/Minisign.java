package io.github.gjaku1031.pocketop.catalog;

import io.github.gjaku1031.pocketop.text.NotShown;

import org.bouncycastle.crypto.digests.Blake2bDigest;
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;

import java.nio.charset.StandardCharsets;
import java.security.SignatureException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

/**
 * minisign 서명 확인 (https://jedisct1.github.io/minisign/). 만드는 쪽은 공식 프로그램이다 (tools/ci/ext-publish.sh).
 * <pre>
 * 공개키:  base64( "Ed" ‖ 키 번호 8 ‖ Ed25519 공개키 32 )
 * 서명:    1 untrusted comment: …          (서명되지 않는다. 읽지 않는다)
 *          2 base64( "ED" ‖ 키 번호 8 ‖ Ed25519( BLAKE2b-512(파일) ) 64 )
 *          3 trusted comment: …
 *          4 base64( Ed25519( 2 의 서명 64 ‖ 3 의 글 ) 64 )
 * </pre>
 * 파일을 해시하지 않고 서명하는 옛 꼴("Ed")은 받지 않는다: 우리가 만들지 않는 것을 받을 까닭이 없다.
 */
final class Minisign {
    private static final String TRUSTED = "trusted comment: ";
    private static final int KEY_ID = 8, KEY = 32, SIGNATURE = 64;

    private Minisign() { }

    /**
     * @param keys 믿는 공개키들 (base64). 서명의 키 번호와 같은 것으로만 확인한다
     * @return 확인된 trusted comment
     * @throws SignatureException 맞지 않는다. 글은 로그용이다
     */
    static String verify(byte[] file, byte[] signature, List<String> keys) throws SignatureException {
        String[] lines = new String(signature, StandardCharsets.UTF_8).split("\n", -1);
        if (lines.length < 4) throw new SignatureException("서명 파일이 네 줄이 아님");
        byte[] sig = decode(lines[1], 2 + KEY_ID + SIGNATURE, "서명");
        if (sig[0] != 'E' || sig[1] != 'D') throw new SignatureException("모르는 서명 방식");
        if (!lines[2].startsWith(TRUSTED)) throw new SignatureException("trusted comment 가 없음");
        String comment = stripCr(lines[2]).substring(TRUSTED.length());
        byte[] global = decode(lines[3], SIGNATURE, "둘째 서명");
        byte[] id = Arrays.copyOfRange(sig, 2, 2 + KEY_ID), body = Arrays.copyOfRange(sig, 2 + KEY_ID, sig.length);

        for (String k : keys) {
            byte[] key = decode(k, 2 + KEY_ID + KEY, "공개키");
            if (key[0] != 'E' || key[1] != 'd') throw new SignatureException("모르는 공개키 방식");
            if (!Arrays.equals(Arrays.copyOfRange(key, 2, 2 + KEY_ID), id)) continue;
            Ed25519PublicKeyParameters pub;
            try {
                pub = new Ed25519PublicKeyParameters(key, 2 + KEY_ID);
            } catch (IllegalArgumentException e) {   // 곡선 위의 점이 아니다: 앱에 박은 값이 틀렸다
                throw new SignatureException("앱의 공개키가 올바르지 않음", e);
            }
            if (!ed25519(pub, body, blake2b(file))) throw new SignatureException("서명이 내용과 맞지 않음");
            if (!ed25519(pub, global, body, comment.getBytes(StandardCharsets.UTF_8))) throw new SignatureException("trusted comment 의 서명이 맞지 않음");
            return comment;
        }
        throw new SignatureException(keys.isEmpty() ? "앱에 공개키가 없음" : "앱이 모르는 키로 서명됨");
    }

    private static boolean ed25519(Ed25519PublicKeyParameters pub, byte[] signature, byte[]... parts) {
        Ed25519Signer s = new Ed25519Signer();
        s.init(false, pub);
        for (byte[] p : parts) s.update(p, 0, p.length);
        return s.verifySignature(signature);
    }

    private static byte[] blake2b(byte[] data) {
        Blake2bDigest d = new Blake2bDigest(512);
        d.update(data, 0, data.length);
        byte[] out = new byte[64];
        d.doFinal(out, 0);
        return out;
    }

    private static byte[] decode(String base64, int length, @NotShown("예외의 글") String what) throws SignatureException {
        byte[] b;
        try {
            b = Base64.getDecoder().decode(stripCr(base64));
        } catch (IllegalArgumentException e) {
            throw new SignatureException(what + " 이(가) base64 가 아님");
        }
        if (b.length != length) throw new SignatureException(what + " 의 길이가 " + b.length + " (" + length + " 이어야 함)");
        return b;
    }

    private static String stripCr(String line) { return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line; }
}
