// 스트림의 네이티브 소켓이 모두 정한 망에 묶이는지 (#64). 진짜 common-c·enet 의 소켓 만드는 파일을 앱과 같은 --wrap=socket 으로
// 링크하고, 안드로이드의 android_setsocknetwork 만 가짜로 둔다. 돌리는 곳: tools/ci/native-test.sh
#include "Limelight-internal.h"

#include <android/multinetwork.h>
#include <enet/enet.h>
#include <jni.h>
#include <stdio.h>

void Java_com_limelight_nvstream_jni_MoonBridge_pocketopSetNetwork(JNIEnv *env, jclass clazz, jlong networkHandle);

// PlatformSockets.c 가 바라는 바깥 것
LiLogMessage LogMessageCb;   // 본가 ec96ea0 부터 로그 콜백은 ListenerCallbacks 가 아니라 이것 (비워 두면 로그를 안 낸다)

static int bound, refuse;
static net_handle_t lastNetwork;

int android_setsocknetwork(net_handle_t network, int fd) {
    (void)fd;
    if (refuse) { errno = EPERM; return -1; }
    bound++;
    lastNetwork = network;
    return 0;
}

#define CHECK(what, cond) do { if (!(cond)) { fprintf(stderr, "실패: %s (%s:%d)\n", what, __FILE__, __LINE__); return 1; } } while (0)

static void use(jlong network) { Java_com_limelight_nvstream_jni_MoonBridge_pocketopSetNetwork(NULL, NULL, network); bound = 0; }

// 듣는 TCP 소켓을 만들어 그 주소를 준다
static int listenLoopback(struct sockaddr_storage *addr) {
    int s = socket(AF_INET, SOCK_STREAM, 0);
    struct sockaddr_in *in = (struct sockaddr_in *)addr;
    socklen_t len = sizeof(*in);
    memset(addr, 0, sizeof(*addr));
    in->sin_family = AF_INET;
    in->sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    if (bind(s, (struct sockaddr *)in, len) != 0 || listen(s, 1) != 0 || getsockname(s, (struct sockaddr *)in, &len) != 0) return -1;
    return s;
}

int main(void) {
    struct sockaddr_storage pc, local;
    SOCKADDR_LEN localLen;
    use(0);
    int listener = listenLoopback(&pc);
    CHECK("시험용 듣는 소켓", listener >= 0);
    unsigned short port = ntohs(((struct sockaddr_in *)&pc)->sin_port);

    SOCKET s = bindUdpSocket(AF_INET, NULL, 0, 0, SOCK_QOS_TYPE_BEST_EFFORT);
    CHECK("망을 정하지 않으면 묶지 않는다", s != INVALID_SOCKET && bound == 0);
    closeSocket(s);

    use(42);
    s = bindUdpSocket(AF_INET, NULL, 0, 0, SOCK_QOS_TYPE_BEST_EFFORT);
    CHECK("영상·소리 (UDP)", s != INVALID_SOCKET && bound == 1 && lastNetwork == 42);
    closeSocket(s);

    s = connectTcpSocket(&pc, sizeof(struct sockaddr_in), port, 2);
    CHECK("연결 (TCP)", s != INVALID_SOCKET && bound == 2);
    closeSocket(s);

    CHECK("내 주소 알아내기 (UDP)", getLocalAddressByUdpConnect(&pc, sizeof(struct sockaddr_in), port, &local, &localLen) == 0 && bound == 3);

    ENetHost *host = enet_host_create(AF_INET, NULL, 1, 1, 0, 0);
    CHECK("제어 (enet)", host != NULL && bound == 4);
    enet_host_destroy(host);

    int u = socket(AF_UNIX, SOCK_STREAM, 0);
    CHECK("망이 아닌 소켓은 그대로", u >= 0 && bound == 4);
    close(u);

    refuse = 1;
    int before = dup(listener);   // 묶지 못한 소켓이 새지 않았는지 다음 번호로 본다
    close(before);
    errno = 0;
    s = bindUdpSocket(AF_INET, NULL, 0, 0, SOCK_QOS_TYPE_BEST_EFFORT);
    int why = errno, after = dup(listener);
    CHECK("묶지 못하면 소켓을 주지 않는다", s == INVALID_SOCKET && why == EPERM);
    CHECK("묶지 못한 소켓은 닫는다", after == before);
    close(after);
    close(listener);
    puts("스트림 소켓 묶기 시험 통과");
    return 0;
}
