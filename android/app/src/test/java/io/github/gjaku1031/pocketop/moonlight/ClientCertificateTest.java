package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.nvstream.http.PairingManager;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 스트림 PC 에 페어링한 인증서와 열쇠 (Bouncy Castle 이 만들고 읽는다): 라이브러리의 판이 바뀌어도 전에 만든 것을 그대로 읽어야 한다.
 * 읽지 못하면 앱이 새로 만들어 덮어쓰고, 페어링한 PC 마다 다시 페어링해야 한다.
 */
class ClientCertificateTest {
    /** Bouncy Castle 1.81 로 지은 앱의 코드가 만든 client.crt 그대로. 이 시험에만 쓰는 것이다 */
    private static final String OLD_CERT = """
            -----BEGIN CERTIFICATE-----
            MIICxjCCAa6gAwIBAgIIZcKLEm+DMyQwDQYJKoZIhvcNAQELBQAwIzEhMB8GA1UE
            AwwYTlZJRElBIEdhbWVTdHJlYW0gQ2xpZW50MB4XDTI2MTIyNjA2MjEyM1oXDTQ2
            MTIyNjA2MjEyM1owIzEhMB8GA1UEAwwYTlZJRElBIEdhbWVTdHJlYW0gQ2xpZW50
            MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAqwKAu116K74ajr6wBblk
            bwOv5HpnzMn1wYMRBIIvbV8pceJuVb1hlELoOArEMldUmycPCA0+GglMPLDBR9Ao
            tSVrZA/LjM8fQXgC/ucOTEHUTZqrT/9KHwqSj027XSVKzCaWcDQAicA80ThjfDb2
            jEnjTS+R26zTO06Mu5VPJ1OD0TH+9DGCIHfR77cgVJi1Hquf3RdNO5oqm4XLknT3
            osksL5+mxTgUu9CIq74snJsTrLwx3fBDhszTI6OQvG3WeHGqkTCN7PjQcZgS5AGp
            2ssqoNCpGwV8enV3FfZpN94tWPtQpr8UxG9nkVye4JtC71KKj9t2gTDDPOJYgnxx
            PwIDAQABMA0GCSqGSIb3DQEBCwUAA4IBAQAUYubYzPsyIcjFjoCppc2k+u/aKp+J
            kDRstRUa6XdVhV5yCCFttUadHshEapj+GGFZy7OjBdqgJNjX9Nxu1Z2iuF2E3gIi
            G7I/pQQ+3nlPNyQ7p9AH6BpNBrn/E9u4Wkjl/ABDEqzQPfGxZWbel9ZJdraAly/R
            r2I/barYAYTRRE81KEeIM68MyFeVj+3dVNPxExus0w/qzIdPTuoulKXaAced/QJT
            0Zfw2kwLjbed2Zd2hewx2rvDyFH65uxefzilfF3zm+Wx4Oz2wl6I0SVqXfF5YFqq
            8a0YktOs8TLeS/H/UyLmbew+Hwk4y1J3kSUrIXGh0ebu102ZYDruB4Bz
            -----END CERTIFICATE-----
            """;
    /** 위 인증서의 client.key (PKCS#8 바이트의 base64). 이 시험에만 쓰는 것이다 */
    private static final String OLD_KEY = """
            MIIEvgIBADANBgkqhkiG9w0BAQEFAASCBKgwggSkAgEAAoIBAQCrAoC7XXorvhqOvrAFuWRvA6/kemfMyfXBgxEEgi9tXylx4m5V
            vWGUQug4CsQyV1SbJw8IDT4aCUw8sMFH0Ci1JWtkD8uMzx9BeAL+5w5MQdRNmqtP/0ofCpKPTbtdJUrMJpZwNACJwDzROGN8NvaM
            SeNNL5HbrNM7Toy7lU8nU4PRMf70MYIgd9HvtyBUmLUeq5/dF007miqbhcuSdPeiySwvn6bFOBS70IirviycmxOsvDHd8EOGzNMj
            o5C8bdZ4caqRMI3s+NBxmBLkAanayyqg0KkbBXx6dXcV9mk33i1Y+1CmvxTEb2eRXJ7gm0LvUoqP23aBMMM84liCfHE/AgMBAAEC
            ggEAAw2u9WyLrNtSf8nOJCLhrvfdaND6InNlSoo3JM+ny/6HSCgNcaDDYJwkp6DZleF6pSovX/QAY5VKiWIe9GxCasUKd6iKENoO
            fIeJerpcfS+D6hPFZovLiikEvRrhvFS0g8UM/1+CJBgZA/8mznVFiwvqILZoQV2zlGv9xrwO6LWuXXT2J03+/uTBYLPX4MOnv+ui
            bEp9NdjLIaMWKJHrHPLyNpDh6dBLj4aE4OQblHUT3DWZbDo0lE4Fchgnw4e0zoibwpyguuBARvs+h0GN35gXh9fcgNOsq5zDf8Qt
            brwzbnlVTp5nagchmKt/9hHzTxYyPjqXyG3I8G70q5fu4QKBgQDt649clGnbubFu3MmeOkAqT8fB5vtRtLhW0O3hYkuS0LEiIqMg
            dWQnQ3QFJA7HSeGMG+8aGqmi36Nw20ZxLrsKzTR/gwi6/4xm55itnvBLwZzHOmXvFYQwygH9h95fpLH3OnbNhZmZSqL2+mOFDj9+
            m/aceHSlFWzxJn5bv2UlNwKBgQC4AUjrp7tv/nzSWO/sT952Jjgse+uxHS9pSu5iGzn8P1b/nWzYeo55uqlugvK8WjozIaO2KvLx
            vEgw5jFr65JtdoImtGWOZ8gFiDonR8Iih6KhgK1SrNApfQIY87xEhqB533hfIxWz+CCHYpVJu3A828p7Qojmzai6PwAM31YYOQKB
            gCEdooy+U6WzyRCnRqDxdrDs/d7taZnLz8S1vAadCevbhGw96frAnDoi12lHxY7Tp8M6uCMoBuiWvEcfHkTuvjYYre/5qyNsInzI
            S6YO8194CXxpknqewhGQbIp/eOJTKDpDNvoQWHrPurMp0uRYQVo8Fy1cTtATlWBTfU8D6u4tAoGBAJEiEk4top4XcITJOZR++sze
            IHiV1bWBe5/lRlmDeB0KKKi9lti48h/5pyJPjv4ZfMZPxj0taypYg+ht6JVi3cARNV8p8uB74zzZ0mShKPLrYM9aG1uWiynuO/VK
            ajjypyj5powDtF6bW6ztiSr6+PBHvFG0jR7fIDKm9ncwwUuhAoGBANeCq5Lrz66ySgb0IBKz2NHrCz6sFF52QmQGQxfurLhc8FBW
            LkGylDT9b0h85bMUaoL1XQx3d8JPubqC8S0cX2zOTWoCeNf0PjwuCtkZUHGrBH9dFb6Zm02FfR/7gjbMo+P8ckNcH9V2vgXXwtqY
            f0j7dKrgdasbrOTDLeBtltdt
            """;

    @TempDir File files;

    private AndroidCryptoProvider open() {
        Context app = new ContextWrapper(null) {
            @Override public File getFilesDir() { return files; }
        };
        return new AndroidCryptoProvider(app);
    }

    private File file(String name) { return new File(files, "moonlight/" + name); }

    /** PC 가 보는 것: 열쇠로 한 서명이 인증서로 풀린다 (페어링과 TLS 가 함께 기대는 것) */
    private static void assertPair(PrivateKey key, X509Certificate cert) throws Exception {
        byte[] secret = "secret".getBytes(StandardCharsets.UTF_8);
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(key);
        s.update(secret);
        byte[] signed = s.sign();
        s.initVerify(CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(cert.getEncoded())));
        s.update(secret);
        assertTrue(s.verify(signed));
        assertEquals("RSA", key.getAlgorithm(), "PairingManager 가 이 이름으로 서명 방식을 고른다");
    }

    @Test void 앞_판이_만든_인증서와_열쇠를_그대로_읽는다() throws Exception {
        byte[] pem = OLD_CERT.getBytes(StandardCharsets.US_ASCII), key = Base64.getMimeDecoder().decode(OLD_KEY);
        assertTrue(file("").mkdirs());
        Files.write(file("client.crt").toPath(), pem);
        Files.write(file("client.key").toPath(), key);

        AndroidCryptoProvider p = open();
        X509Certificate want = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem));
        assertArrayEquals(want.getEncoded(), p.getClientCertificate().getEncoded(), "PC 가 기억하는 인증서");
        assertArrayEquals(want.getSignature(), p.getClientCertificate().getSignature(), "페어링의 답에 섞는 서명");
        assertArrayEquals(pem, p.getPemEncodedClientCertificate(), "PC 에 보내는 글");
        assertArrayEquals(key, p.getClientPrivateKey().getEncoded());
        assertPair(p.getClientPrivateKey(), p.getClientCertificate());

        assertArrayEquals(pem, Files.readAllBytes(file("client.crt").toPath()), "새로 만들어 덮어쓰지 않는다");
        assertArrayEquals(key, Files.readAllBytes(file("client.key").toPath()), "새로 만들어 덮어쓰지 않는다");
    }

    @Test void 새로_만든_것을_다시_열어도_같다() throws Exception {
        AndroidCryptoProvider first = open();
        X509Certificate made = first.getClientCertificate();
        assertEquals("CN=NVIDIA GameStream Client", made.getSubjectX500Principal().getName());
        assertPair(first.getClientPrivateKey(), made);
        String pem = Files.readString(file("client.crt").toPath());
        assertTrue(pem.startsWith("-----BEGIN CERTIFICATE-----\n") && pem.endsWith("-----END CERTIFICATE-----\n"), pem);
        assertFalse(pem.contains("\r"), "PC 는 유닉스 줄바꿈만 받는다");

        AndroidCryptoProvider again = open();
        assertArrayEquals(made.getEncoded(), again.getClientCertificate().getEncoded());
        assertArrayEquals(first.getClientPrivateKey().getEncoded(), again.getClientPrivateKey().getEncoded());
        assertArrayEquals(first.getPemEncodedClientCertificate(), again.getPemEncodedClientCertificate());
    }

    @Test void 페어링의_AES_는_표준의_본보기와_같다() throws Exception {
        // FIPS 197 부록 C.1 (AES-128). PC 는 제 라이브러리로 풀어 같은 값이어야 한다
        HexFormat hex = HexFormat.of();
        byte[] key = hex.parseHex("000102030405060708090a0b0c0d0e0f"), plain = hex.parseHex("00112233445566778899aabbccddeeff");
        byte[] sealed = aes("encryptAes", plain, key);
        assertEquals("69c4e0d86a7b0430d8cdb78070b4c55a", hex.formatHex(sealed));
        assertArrayEquals(plain, aes("decryptAes", sealed, key));
    }

    /** 상류의 private 메서드라 이름으로 부른다: 시험하려고 상류 파일을 고치지 않는다 */
    private static byte[] aes(String method, byte[] data, byte[] key) throws Exception {
        Method m = PairingManager.class.getDeclaredMethod(method, byte[].class, byte[].class);
        m.setAccessible(true);
        return (byte[]) m.invoke(null, data, key);
    }
}
