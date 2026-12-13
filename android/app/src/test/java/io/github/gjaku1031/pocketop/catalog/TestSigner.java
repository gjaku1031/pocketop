package io.github.gjaku1031.pocketop.catalog;

import org.bouncycastle.crypto.digests.Blake2bDigest;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/** 시험에서 그때그때 만드는 minisign 키와 서명. 진짜 프로그램이 만든 것과 같은 꼴인지는 MinisignTest 가 본다 */
final class TestSigner {
    private final Ed25519PrivateKeyParameters key;
    private final byte[] id;

    TestSigner(int seed) { this(seed, seed); }

    /** @param idSeed 키 번호만 따로: 번호는 비밀이 아니라 누구나 같은 것을 적을 수 있다 */
    TestSigner(int seed, int idSeed) { this(seed, new byte[]{(byte) idSeed, 1, 2, 3, 4, 5, 6, 7}); }

    /** @param id 키 번호 여덟 바이트 */
    TestSigner(int seed, byte[] id) {
        byte[] k = new byte[32];
        Arrays.fill(k, (byte) seed);
        key = new Ed25519PrivateKeyParameters(k, 0);
        this.id = id;
    }

    String publicKey() { return base64(join("Ed".getBytes(StandardCharsets.US_ASCII), id, key.generatePublicKey().getEncoded())); }

    /** CI 가 서명하는 꼴 */
    byte[] index(byte[] file, long timestamp) { return sign(file, "timestamp:" + timestamp + "\tfile:index.json"); }

    byte[] sign(byte[] file, String comment) {
        Blake2bDigest d = new Blake2bDigest(512);
        d.update(file, 0, file.length);
        byte[] hash = new byte[64];
        d.doFinal(hash, 0);
        byte[] sig = ed25519(hash);
        return ("untrusted comment: 시험\n" + base64(join("ED".getBytes(StandardCharsets.US_ASCII), id, sig)) + "\ntrusted comment: " + comment + "\n"
                + base64(ed25519(join(sig, comment.getBytes(StandardCharsets.UTF_8)))) + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private byte[] ed25519(byte[] message) {
        Ed25519Signer s = new Ed25519Signer();
        s.init(true, key);
        s.update(message, 0, message.length);
        return s.generateSignature();
    }

    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : parts) b.write(p, 0, p.length);
        return b.toByteArray();
    }

    private static String base64(byte[] b) { return Base64.getEncoder().encodeToString(b); }
}
