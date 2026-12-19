// common-c 의 PlatformCrypto.c 가 묶인 OpenSSL 과 맞게 도는지 (#9). tools/ci/native-test.sh 가 돌린다.
// 기대값은 NIST 의 시험값과, 다른 구현(pyca/cryptography)으로 낸 값이다. OpenSSL 로 암호화해 OpenSSL 로 푸는 것만 보면 둘 다 틀려도 모른다.
#include "Limelight-internal.h"
#include <openssl/crypto.h>

// PlatformCrypto.c 가 바라는 바깥 것 (본가 ec96ea0 부터 로그 콜백, 앱에서는 Connection.c 에 있다). 비워 두면 로그를 안 낸다
LiLogMessage LogMessageCb;

#define CHECK(x) do { if (!(x)) { fprintf(stderr, "%s:%d: 실패: %s\n", __FILE__, __LINE__, #x); exit(1); } } while (0)

static int hex(const char* s, unsigned char* out) {
    int n = 0;
    for (; *s; s += 2) {
        unsigned v;
        CHECK(sscanf(s, "%2x", &v) == 1);
        out[n++] = (unsigned char)v;
    }
    return n;
}

static bool same(const unsigned char* got, const char* want) {
    unsigned char w[256];
    int n = hex(want, w);
    return memcmp(got, w, n) == 0;
}

// 영상·제어·RTSP. 한 문맥을 이어 쓰며 IV 만 바꾼다
static void gcm(void) {
    unsigned char key[16], iv[16], iv16[16], plain[256], enc[256], dec[256], tag[16];
    unsigned char text[] = "pocketop control message";
    int len, n;
    hex("feffe9928665731c6d6a8f9467308308", key);
    hex("cafebabefacedbaddecaf888", iv);
    n = hex("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a72"
            "1c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b391aafd255", plain);
    PPLT_CRYPTO_CONTEXT e = PltCreateCryptoContext(0), d = PltCreateCryptoContext(1);
    CHECK(e && d);

    CHECK(PltEncryptMessage(e, ALGORITHM_AES_GCM, 0, key, 16, iv, 12, tag, 16, plain, n, enc, &len));
    CHECK(len == n);
    CHECK(same(enc, "42831ec2217774244b7221b784d0d49ce3aa212f2c02a4e035c17e2329aca12e"
                    "21d514b25466931c7d8f6a5aac84aa051ba30b396a0aac973d58e091473f5985"));
    CHECK(same(tag, "4d5c2af327cd64a62cf35abd2ba6fab4"));
    CHECK(PltDecryptMessage(d, ALGORITHM_AES_GCM, 0, 0, 1, key, 16, iv, 12, tag, 16, enc, n, dec, &len));
    CHECK(len == n && memcmp(dec, plain, n) == 0);

    n = sizeof(text) - 1;
    for (int i = 0; i < 16; i++) iv[i] = iv16[i] = (unsigned char)i;
    CHECK(PltEncryptMessage(e, ALGORITHM_AES_GCM, 0, key, 16, iv, 12, tag, 16, text, n, enc, &len));
    CHECK(same(enc, "8094e4e428cee139639cd71eecc1d00cf517adea17aa87a3"));
    CHECK(same(tag, "88a88c4200ac62a7348bd811f9b21ba1"));

    // 고친 글은 거절하고, 그 뒤에도 같은 문맥으로 이어 간다
    tag[0] ^= 1;
    CHECK(!PltDecryptMessage(d, ALGORITHM_AES_GCM, 0, 0, 2, key, 16, iv, 12, tag, 16, enc, n, dec, &len));
    tag[0] ^= 1;
    CHECK(PltDecryptMessage(d, ALGORITHM_AES_GCM, 0, 0, 2, key, 16, iv, 12, tag, 16, enc, n, dec, &len));
    CHECK(len == n && memcmp(dec, text, n) == 0);
    // 이미 받은 번호는 다시 받지 않는다
    CHECK(!PltDecryptMessage(d, ALGORITHM_AES_GCM, 0, 0, 2, key, 16, iv, 12, tag, 16, enc, n, dec, &len));

    // 옛 서버의 16바이트 IV: 길이를 바꾸는 CIPHER_FLAG_RESET_IV
    CHECK(PltEncryptMessage(e, ALGORITHM_AES_GCM, CIPHER_FLAG_RESET_IV, key, 16, iv16, 16, tag, 16, text, n, enc, &len));
    CHECK(same(enc, "3a6d77d1ec601de9897a924d50a1023a12ef275f67331d17"));
    CHECK(same(tag, "f9ad97f735dd3dade6e54ae400aef653"));
    CHECK(PltDecryptMessage(d, ALGORITHM_AES_GCM, CIPHER_FLAG_RESET_IV, 0, 3, key, 16, iv16, 16, tag, 16, enc, n, dec, &len));
    CHECK(len == n && memcmp(dec, text, n) == 0);
    PltDestroyCryptoContext(e);
    PltDestroyCryptoContext(d);
}

static void cbc(void) {
    unsigned char key[16], iv[16], buf[64], enc[128], dec[128];
    int a, b, len;
    hex("2b7e151628aed2a6abf7158809cf4f3c", key);
    for (int i = 0; i < 16; i++) iv[i] = (unsigned char)i;

    // 옛 서버의 입력: 꼬리를 채우며 한 흐름으로 잇는다
    PPLT_CRYPTO_CONTEXT e = PltCreateCryptoContext(0);
    memcpy(buf, "first input", 11);
    CHECK(PltEncryptMessage(e, ALGORITHM_AES_CBC, CIPHER_FLAG_PAD_TO_BLOCK_SIZE, key, 16, iv, 16, NULL, 0, buf, 11, enc, &a));
    memcpy(buf, "second input, two blocks", 24);
    CHECK(PltEncryptMessage(e, ALGORITHM_AES_CBC, CIPHER_FLAG_PAD_TO_BLOCK_SIZE, key, 16, iv, 16, NULL, 0, buf, 24, enc + a, &b));
    CHECK(a == 16 && b == 32);
    CHECK(same(enc, "a2ee7c1fbf94790f6e1f91f19e5fef8e72c5618bf93831afc62470f84d1e6dbc4a507fbf9f83e386a35fc44780287107"));
    PltDestroyCryptoContext(e);

    // 소리: 묶음마다 IV 를 다시 놓고 끝까지 푼다. 깨진 묶음 하나가 뒤의 것을 망치지 않는다
    PPLT_CRYPTO_CONTEXT d = PltCreateCryptoContext(0);
    for (int i = 0; i < 3; i++) {
        CHECK(PltDecryptMessage(d, ALGORITHM_AES_CBC, CIPHER_FLAG_RESET_IV | CIPHER_FLAG_FINISH, 0, 0, key, 16, iv, 16, NULL, 0, enc, 16, dec, &len));
        CHECK(len == 11 && memcmp(dec, "first input", 11) == 0);
        CHECK(!PltDecryptMessage(d, ALGORITHM_AES_CBC, CIPHER_FLAG_RESET_IV | CIPHER_FLAG_FINISH, 0, 0, key, 16, iv, 16, NULL, 0, enc, 15, dec, &len));
    }
    PltDestroyCryptoContext(d);
}

int main(void) {
    unsigned char a[32] = { 0 }, b[32] = { 0 };
    gcm();
    cbc();
    PltGenerateRandomData(a, sizeof(a));
    PltGenerateRandomData(b, sizeof(b));
    CHECK(memcmp(a, b, sizeof(a)) != 0);
    printf("platform_crypto_test 통과 (%s)\n", OpenSSL_version(OPENSSL_VERSION));
    return 0;
}
