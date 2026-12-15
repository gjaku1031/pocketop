// Pocketop: 스트림의 네이티브 소켓을 한 망(와이파이·유선)에 묶는다 (#64). 상류에 없는 파일이다.
// 폰에 VPN 앱이 켜져 있으면 같은 집의 PC 로 가는 소켓도 VPN 앱을 한 번 지난다.
// common-c(연결·영상·소리)와 enet(제어)의 socket() 은 링커의 --wrap=socket 으로 모두 여기를 지난다 (CMakeLists.txt).
#include <android/multinetwork.h>
#include <errno.h>
#include <jni.h>
#include <stdatomic.h>
#include <sys/socket.h>
#include <unistd.h>

int __real_socket(int domain, int type, int protocol);
int __wrap_socket(int domain, int type, int protocol);

// 0(NETWORK_UNSPECIFIED)이면 묶지 않는다. 연결 스레드가 쓰고 common-c 의 여러 스레드가 읽는다
static _Atomic net_handle_t pocketopNetwork;

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_pocketopSetNetwork(JNIEnv *env, jclass clazz, jlong networkHandle) {
    (void)env;
    (void)clazz;
    atomic_store(&pocketopNetwork, (net_handle_t)networkHandle);
}

int __wrap_socket(int domain, int type, int protocol) {
    int fd = __real_socket(domain, type, protocol);
    net_handle_t network = atomic_load(&pocketopNetwork);
    if (fd < 0 || network == NETWORK_UNSPECIFIED || (domain != AF_INET && domain != AF_INET6)) return fd;
    if (android_setsocknetwork(network, fd) == 0) return fd;
    // 묶지 못했으면 소켓을 주지 않는다: 이 소켓만 다른 길로 가면 PC 가 보는 주소가 소켓마다 달라진다.
    // 연결이 실패하고, 다시 붙을 때 길을 새로 고른다
    int err = errno;
    close(fd);
    errno = err;
    return -1;
}
