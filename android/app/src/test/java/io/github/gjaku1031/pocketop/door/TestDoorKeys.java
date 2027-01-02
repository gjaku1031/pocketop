package io.github.gjaku1031.pocketop.door;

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
}
