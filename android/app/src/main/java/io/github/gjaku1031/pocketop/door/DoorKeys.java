package io.github.gjaku1031.pocketop.door;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 문의 서명과 공개 키 (ADR-0074). 앱은 Android Keystore 의 EC 키로 서명하고({@link #signer}), 상주는 그 공개 키로 확인한다({@link #verifier}).
 * 상주는 공개 키를 앱의 {@code DoorKeyProvider} 에서 {@code content call} 로 받는다 ({@link #fetching}·{@link #parseCall}): binder 가 그 답이
 * 우리 패키지의 프로세스에서 왔음을 보장하므로, 상주를 띄운 셸 명령을 누가 고쳐도 가짜 공개 키를 심지 못한다. 공개 키는 비밀이 아니다.
 * 안드로이드 클래스를 쓰지 않는다 (상주와 단위 시험이 같이 쓴다).
 */
@NotShown("상주의 로그")
public final class DoorKeys {
    /** 서명 알고리즘 (Keystore 의 EC P-256 키) */
    static final String ALGORITHM = "SHA256withECDSA";
    /** {@code DoorKeyProvider} 의 authority 꼬리 ({@code <패키지>.door}), 부르는 method, 답의 열쇠 */
    public static final String AUTHORITY_TAIL = ".door", METHOD = "key", RESULT = "pocketop_door_key";
    /** 공개 키를 다시 받는 간격의 아래 한도: 맞지 않는 서명이 잇달아도 {@code content} 를 1분에 한 번만 띄운다 */
    static final long REFETCH_MS = 60_000;

    private DoorKeys() { }

    /**
     * 비밀 키로 서명하는 쪽을 만든다. 시험은 소프트웨어 키를 넣는다.
     *
     * @param key 앱의 비밀 키 (Keystore 의 것이면 키는 밖으로 나오지 않고 서명만 한다)
     * @return 서명하는 쪽
     */
    public static DoorAuth.Signer signer(PrivateKey key) {
        return message -> {
            try {
                Signature s = Signature.getInstance(ALGORITHM);
                s.initSign(key);
                s.update(message.getBytes(StandardCharsets.UTF_8));
                return Base64.getEncoder().encodeToString(s.sign());
            } catch (GeneralSecurityException | RuntimeException e) {
                throw new IOException("서명하지 못함", e);
            }
        };
    }

    /**
     * 공개 키로 서명을 확인하는 쪽을 만든다 (문 쪽).
     *
     * @param key 앱의 공개 키
     * @return 확인하는 쪽 (꼴이 틀린 서명은 거짓)
     */
    public static DoorAuth.Verifier verifier(PublicKey key) {
        return (message, signature) -> {
            try {
                Signature s = Signature.getInstance(ALGORITHM);
                s.initVerify(key);
                s.update(message.getBytes(StandardCharsets.UTF_8));
                return s.verify(Base64.getDecoder().decode(signature));
            } catch (GeneralSecurityException | RuntimeException e) {
                return false;
            }
        };
    }

    /**
     * 공개 키를 글로 바꾼다 (Provider 의 답과 {@code .pub} 파일에 쓰는 꼴).
     *
     * @param key 공개 키
     * @return X.509 꼴의 base64 (Provider 의 답)
     */
    public static String encode(PublicKey key) { return Base64.getEncoder().encodeToString(key.getEncoded()); }

    /**
     * {@link #encode} 의 글을 EC 공개 키로 되돌린다.
     *
     * @param text {@link #encode} 의 글
     * @return 공개 키, 꼴이 틀리면 null
     */
    public static PublicKey decode(String text) {
        try {
            return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(text)));
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
    }

    /**
     * {@code content call} 의 출력에서 공개 키 글을 꺼낸다. 꼴: {@code Result: Bundle[{pocketop_door_key=MFkw…}]}. 판에 따라
     * {@code Bundle[mParcelledData…]} 처럼 풀지 않은 꼴이면 읽지 못한다(null).
     *
     * @param out {@code content call} 의 표준 출력
     * @return base64 글, 없으면 null
     */
    public static String parseCall(String out) {
        if (out == null) return null;
        int i = out.indexOf(RESULT + "=");
        if (i < 0) return null;
        int start = i + RESULT.length() + 1, end = start;
        while (end < out.length() && isBase64(out.charAt(end))) end++;
        return end > start ? out.substring(start, end) : null;
    }

    private static boolean isBase64(char c) {
        return c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '+' || c == '/' || c == '=';
    }

    /**
     * 상주가 {@code content call} 로 띄울 인자 배열 (셸을 거치지 않는다).
     *
     * @param pkg 앱의 패키지 이름 (띄울 때 받은 것, {@link #validPackage} 를 지난 것)
     * @return 인자 배열
     */
    public static String[] callArgs(String pkg) {
        return new String[]{"/system/bin/content", "call", "--uri", "content://" + pkg + AUTHORITY_TAIL, "--method", METHOD};
    }

    /**
     * 패키지 이름이 안전한 꼴인지 본다: 상주는 받은 이름을 URI 에 넣어 {@code content call} 을 띄운다.
     *
     * @param pkg 상주가 시작 인자로 받은 패키지 이름
     * @return 안드로이드 패키지 이름의 꼴이다 (셸·URI 에 넣어도 되는 글자만)
     */
    public static boolean validPackage(String pkg) { return pkg != null && pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"); }

    /**
     * 상주 쪽: 앱의 Provider 에게서 공개 키 글을 받는다 ({@code content call}, 셸 없이 인자 배열로). 5초 안에 끝나지 않거나 못 읽으면 null.
     *
     * @param pkg 앱의 패키지 이름
     * @return base64 글, 또는 null
     */
    public static String fetchFromProvider(String pkg) {
        if (!validPackage(pkg)) return null;
        Process p = null;
        try {
            p = new ProcessBuilder(callArgs(pkg)).redirectErrorStream(true).start();
            p.getOutputStream().close();
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            Process q = p;
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    for (int n; (n = q.getInputStream().read(buf)) > 0; ) synchronized (b) { b.write(buf, 0, n); }
                } catch (IOException ignored) {
                    // 프로세스가 끝났다
                }
            }, "pocketop-door-key");
            reader.start();
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) return null;
            reader.join(1_000);
            synchronized (b) { return parseCall(b.toString(StandardCharsets.UTF_8.name())); }
        } catch (IOException | RuntimeException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (p != null) p.destroyForcibly();
        }
    }

    // ================= 상주의 제 키 (문 → 앱 증명) =================
    /**
     * 상주의 공개 키 파일 경로. 포트 파일과 같은 폴더라 셸만 쓰고 앱은 읽기만 한다.
     *
     * @param portFile 상주의 포트 파일 ({@code /data/local/tmp/pocketop-<문>.port})
     * @return 그 옆의 공개 키 파일 ({@code .pub})
     */
    public static String pubFile(String portFile) {
        return (portFile.endsWith(".port") ? portFile.substring(0, portFile.length() - ".port".length()) : portFile) + ".pub";
    }

    /**
     * 상주 쪽: 뜰 때 제 EC 키를 메모리에서 만들고 공개 키를 포트 파일 옆에 적는다 (셸만 쓰는 폴더, 0644). 포트 파일보다 먼저 부른다:
     * 앱이 새 포트를 읽을 때 새 공개 키가 이미 있게. 비밀 키는 이 프로세스 밖으로 나가지 않는다.
     *
     * @param portFile 이 상주의 포트 파일
     * @return 문 증명에 쓰는 서명하는 쪽
     * @throws IOException 키를 만들거나 적지 못했다
     */
    public static DoorAuth.Signer selfKey(String portFile) throws IOException {
        java.security.KeyPair k;
        try {
            java.security.KeyPairGenerator g = java.security.KeyPairGenerator.getInstance("EC");
            g.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            k = g.generateKeyPair();
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IOException("상주 키를 만들지 못함", e);
        }
        String file = pubFile(portFile);
        java.nio.file.Path tmp = new java.io.File(file + ".tmp").toPath();
        java.nio.file.Files.write(tmp, (encode(k.getPublic()) + "\n").getBytes(StandardCharsets.UTF_8));
        java.nio.file.Files.setPosixFilePermissions(tmp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"));
        java.nio.file.Files.move(tmp, new java.io.File(file).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return signer(k.getPrivate());
    }

    /**
     * 앱 쪽: 상주가 적어 둔 공개 키로 문의 증명을 확인한다. 확인할 때마다 파일을 읽는다 (상주가 다시 뜨면 키가 바뀐다). 파일이 없거나 꼴이 틀리면 거짓.
     * 그 폴더는 셸만 쓰므로, 공개 키를 믿는 근거는 포트 파일을 믿는 것과 같다.
     *
     * @param pubFile {@link #pubFile} 의 경로
     * @return 확인하는 쪽
     */
    public static DoorAuth.Verifier residentKey(String pubFile) {
        return (message, signature) -> {
            String text;
            try {
                text = new String(java.nio.file.Files.readAllBytes(new java.io.File(pubFile).toPath()), StandardCharsets.UTF_8).trim();
            } catch (IOException | RuntimeException e) {
                return false;
            }
            PublicKey key = decode(text);
            return key != null && verifier(key).verify(message, signature);
        };
    }

    /**
     * 상주 쪽의 확인하는 쪽: 그 패키지의 Provider 에게서 공개 키를 받는다 ({@link #fetching}·{@link #fetchFromProvider}).
     *
     * @param pkg 앱의 패키지 이름 (시작 인자)
     * @return 확인하는 쪽
     */
    public static DoorAuth.Verifier forPackage(String pkg) {
        return fetching(() -> fetchFromProvider(pkg), () -> System.nanoTime() / 1_000_000L);
    }

    /**
     * 공개 키를 처음 쓸 때 받고, 서명이 맞지 않으면 1분에 한 번까지 다시 받아 한 번 더 확인한다 (앱 데이터를 지워 키가 새로 생긴 경우).
     *
     * @param fetch 공개 키 글을 받아 오는 일 (상주: {@code content call}). 못 받으면 null
     * @param now   단조 시계 (ms)
     * @return 확인하는 쪽 (상주의 문 스레드 하나가 쓴다)
     */
    public static DoorAuth.Verifier fetching(Supplier<String> fetch, LongSupplier now) {
        return new DoorAuth.Verifier() {
            private PublicKey key;
            private long fetched = Long.MIN_VALUE / 2;

            @Override public synchronized boolean verify(String message, String signature) {
                if (key != null && verifier(key).verify(message, signature)) return true;
                if (now.getAsLong() - fetched < REFETCH_MS) return false;
                fetched = now.getAsLong();
                PublicKey fresh = decode(String.valueOf(fetch.get()));
                if (fresh == null) return false;
                key = fresh;
                return verifier(key).verify(message, signature);
            }
        };
    }
}
