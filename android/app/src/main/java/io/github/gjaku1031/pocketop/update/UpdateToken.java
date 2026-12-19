package io.github.gjaku1031.pocketop.update;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.time.Instant;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 업데이트 토큰 (GitHub fine-grained, 이 저장소 Contents 읽기). 사용자가 폰에 한 번 붙여 넣는다 (ADR-0013).
 * 앱 전용 SharedPreferences 에 Android Keystore 의 AES 키로 암호화해 둔다. 키는 폰 밖으로 나가지 않으므로
 * 백업·adb 로 prefs 파일을 꺼내도 토큰을 읽을 수 없다. 토큰은 로그에 쓰지 않는다.
 */
final class UpdateToken {
    private static final String TAG = "PocketopUpdate";
    private static final String KEY_ALIAS = "pocketop-update-token";
    private static final String IV = "token.iv", DATA = "token.data", EXPIRY = "token.expiry", UNNEEDED = "token.unneeded";

    private final SharedPreferences p;

    UpdateToken(SharedPreferences p) { this.p = p; }

    /** 저장된 토큰이 있는지 (풀어 보지 않는다: 메인 스레드에서 불러도 된다) */
    boolean stored() { return p.contains(DATA); }

    /** 저장된 토큰 (없거나 풀지 못하면 null). Keystore 를 쓰므로 뒷 스레드에서 */
    String get() {
        String iv = p.getString(IV, null), data = p.getString(DATA, null);
        if (iv == null || data == null) return null;
        try {
            return decrypt(key(), iv, data);
        } catch (Exception e) {
            // 키가 사라졌거나(앱 데이터 일부 복원 등) 내용이 깨짐 → 다시 붙여 넣게 한다.
            // 0.5.3 이하에서 넣고 0.5.5 를 거치지 않은 토큰(이름을 바꾸기 전의 키로 잠김)도 여기로 온다
            Log.w(TAG, "업데이트 토큰을 풀지 못함: " + e.getClass().getSimpleName());
            return null;
        }
    }

    private static String decrypt(SecretKey k, String iv, String data) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(data, Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    /** Keystore 에 있는 키 (없으면 null, 만들지 않는다) */
    private static SecretKey existing(String alias) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(alias, null);
        return e instanceof KeyStore.SecretKeyEntry ? ((KeyStore.SecretKeyEntry) e).getSecretKey() : null;
    }

    /** Keystore 를 쓰므로 뒷 스레드에서 (처음엔 키도 만든다) */
    void set(String token) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        byte[] data = c.doFinal(token.getBytes(StandardCharsets.UTF_8));
        // 새 토큰의 만료일은 다음 확인 때 GitHub 응답에서 다시 읽는다
        p.edit().putString(IV, Base64.encodeToString(c.getIV(), Base64.NO_WRAP))
                .putString(DATA, Base64.encodeToString(data, Base64.NO_WRAP))
                .remove(EXPIRY).remove(UNNEEDED).apply();
    }

    void clear() { p.edit().remove(IV).remove(DATA).remove(EXPIRY).remove(UNNEEDED).apply(); }

    /** 저장소가 공개돼 이 토큰을 쓰지 않는다 (마지막 확인에서 본 것) */
    boolean unneeded() { return stored() && p.getBoolean(UNNEEDED, false); }

    void setUnneeded(boolean yes) { if (yes != p.getBoolean(UNNEEDED, false)) p.edit().putBoolean(UNNEEDED, yes).apply(); }

    /** 마지막 확인에서 본 만료 시각 (모르면 null) */
    Instant expiry() {
        long ms = p.getLong(EXPIRY, 0);
        return ms == 0 ? null : Instant.ofEpochMilli(ms);
    }

    void setExpiry(Instant t) {
        if (t != null) p.edit().putLong(EXPIRY, t.toEpochMilli()).apply();
    }

    private static SecretKey key() throws Exception {
        SecretKey have = existing(KEY_ALIAS);
        if (have != null) return have;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }
}
