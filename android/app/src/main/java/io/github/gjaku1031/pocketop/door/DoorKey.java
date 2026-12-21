package io.github.gjaku1031.pocketop.door;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;

/**
 * 앱이 상주 셋의 문에서 앱임을 보이는 서명 키 (ADR-0074). Android Keystore 의 EC P-256 키라 비밀 키는 keystore2 밖으로 나오지 않는다:
 * 앱의 파일에도, 앱 메모리에도, 상주의 시작 인자에도 없다. 앱과 uid 가 같은 게스트가 이 키로 서명하려면 keystore2 에 binder 로 직접 말해야 한다.
 * 공개 키는 {@code connectrace.DoorKeyProvider} 가 상주에게 내준다. 프로세스마다 하나, 아무 스레드에서.
 */
@NotShown("로그")
public final class DoorKey {
    public static final String TAG = "PocketopDoorKey";
    private static final String STORE = "AndroidKeyStore", ALIAS = "pocketop-door";
    /** 서명에 걸린 시간을 로그에 남기는 횟수: 처음 몇 번과 그 뒤 이만큼마다 (S24U 에서 값을 잰다, 개인 정보 없음) */
    private static final int LOG_FIRST = 3, LOG_EVERY = 200;
    private static int signs;

    private DoorKey() { }

    /**
     * Android Keystore 의 앱 키로 서명하는 쪽을 만든다. 서명마다 Keystore 를 거치므로 메인 스레드에서 쓰지 않는다.
     *
     * @return 문에 쓰는 서명하는 쪽 (키가 없으면 처음 서명할 때 만든다)
     */
    public static DoorAuth.Signer signer() {
        return message -> {
            long t0 = SystemClock.elapsedRealtime();
            String sig;
            try {
                sig = DoorKeys.signer(privateKey()).sign(message);
            } catch (GeneralSecurityException | IOException | RuntimeException e) {
                Log.w(TAG, "문 서명 실패", e);
                throw new IOException("서명하지 못함", e);
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            int n;
            synchronized (DoorKey.class) { n = ++signs; }
            if (n <= LOG_FIRST || n % LOG_EVERY == 0) Log.i(TAG, "문 서명 " + n + "번째: " + ms + "ms");
            return sig;
        };
    }

    /**
     * 앱 서명 키의 공개 키. 앱의 ContentProvider 가 상주에게 건넨다.
     *
     * @return 공개 키 (키가 없으면 만든다)
     * @throws GeneralSecurityException Keystore 를 쓰지 못함
     * @throws IOException Keystore 를 읽지 못함
     */
    public static synchronized PublicKey publicKey() throws GeneralSecurityException, IOException {
        KeyStore ks = load();
        if (!ks.containsAlias(ALIAS)) create();
        return load().getCertificate(ALIAS).getPublicKey();
    }

    private static synchronized PrivateKey privateKey() throws GeneralSecurityException, IOException {
        KeyStore ks = load();
        if (!ks.containsAlias(ALIAS)) { create(); ks = load(); }
        return (PrivateKey) ks.getKey(ALIAS, null);
    }

    private static KeyStore load() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance(STORE);
        ks.load(null);
        return ks;
    }

    private static void create() throws GeneralSecurityException {
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, STORE);
        g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build());
        g.generateKeyPair();
        Log.i(TAG, "문 서명 키를 새로 만듦");
    }
}
