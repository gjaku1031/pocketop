package io.github.gjaku1031.pocketop.connectrace;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;

/** 시험의 문 서명 키: Keystore 대신 JVM 의 소프트웨어 EC P-256 키 (서명·확인의 꼴은 같다) */
public final class TestDoorKeys {
    public final KeyPair pair;
    /** 이 키로 띄운 상주가 만든 제 키 (문 → 앱 증명) */
    public final KeyPair resident;

    private TestDoorKeys(KeyPair pair, KeyPair resident) { this.pair = pair; this.resident = resident; }

    /** @return 새 키 */
    public static TestDoorKeys make() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return new TestDoorKeys(g.generateKeyPair(), g.generateKeyPair());
        } catch (GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }

    /** @return 앱 쪽 */
    public DoorAuth.Signer signer() { return DoorKeys.signer(pair.getPrivate()); }

    /** @return 상주 쪽 */
    public DoorAuth.Verifier verifier() { return DoorKeys.verifier(pair.getPublic()); }

    /** @return 앱 쪽 (서명 키와 상주의 공개 키) */
    public DoorAuth.App app() { return new DoorAuth.App(signer(), DoorKeys.verifier(resident.getPublic())); }

    /** @return 문 쪽 (앱의 공개 키와 상주의 제 키) */
    public DoorAuth.Door door() { return new DoorAuth.Door(verifier(), DoorKeys.signer(resident.getPrivate())); }

    /** @return 앞 판의 HMAC 토큰 꼴 (64자 hex) */
    public static String legacyToken() {
        StringBuilder b = new StringBuilder();
        java.security.SecureRandom r = new java.security.SecureRandom();
        for (int i = 0; i < 32; i++) b.append(String.format("%02x", r.nextInt(256)));
        return b.toString();
    }

    /** 앞 판 문 쪽 (시험이 옛 상주를 흉내 낸다): 토큰을 아는지 확인하고 증명한다 */
    public static DoorAuth.Refusal serveLegacy(java.io.InputStream in, java.io.OutputStream out, String token, String hello, String bind)
            throws java.io.IOException {
        String mine = "0123456789abcdef0123456789abcdef";
        DoorAuth.writeLine(out, hello + " " + mine);
        String[] a = DoorAuth.readLine(in).split(" ");
        if (a.length != 2 || !a[1].equals(DoorAuth.mac(token, bind + "c" + mine))) return DoorAuth.Refusal.PROOF;
        DoorAuth.writeLine(out, DoorAuth.mac(token, bind + "s" + a[0]));
        return null;
    }
}
