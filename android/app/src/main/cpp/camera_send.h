/* 카메라의 장을 게스트로 가는 소켓에 쓴다. 안드로이드 없이 시험한다 (test/camera_send_test.c). */
#ifndef POCKETOP_CAMERA_SEND_H
#define POCKETOP_CAMERA_SEND_H
#include <errno.h>
#include <poll.h>
#include <stddef.h>
#include <stdint.h>
#include <sys/socket.h>
#include <time.h>

/* 막히지 않는 소켓에서 자리를 기다리는 한도. 카메라 스레드가 이보다 오래 서면 그동안 사람이 카메라를 꺼도 꺼지지 않는다.
 * 한 장(1.4MB)이 가는 데는 몇 ms 이므로, 넘으면 게스트가 읽지 않는 것이다 */
#define POCKETOPCAM_WAIT_MS 100

static long pocketopcam_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000L + t.tv_nsec / 1000000;
}

/* 보낸 바이트 수를 돌려준다. len 보다 작으면 자리가 없어 그만둔 것이다. 끊겼으면 -errno.
 * 막히는 소켓(지금 판)은 스스로 SO_SNDTIMEO 만큼 기다린 뒤 EAGAIN 을 낸다. 막히지 않는 소켓(avf 의 vsock. 앱은 그 옵션을 바꾸지 못한다)은 여기서 기다린다. */
static ssize_t pocketopcam_send(int fd, const uint8_t *p, size_t len, int nonblock) {
    size_t sent = 0;
    long end = pocketopcam_ms() + POCKETOPCAM_WAIT_MS;
    while (sent < len) {
        ssize_t n = send(fd, p + sent, len - sent, MSG_NOSIGNAL);
        if (n > 0) {
            sent += (size_t)n;
            continue;
        }
        if (n == 0) return -EPIPE;
        if (errno == EINTR) continue;
        if (errno != EAGAIN) return -errno;
        long left = end - pocketopcam_ms();
        if (!nonblock || left <= 0) break;
        struct pollfd w = {.fd = fd, .events = POLLOUT};
        poll(&w, 1, (int)left);
    }
    return (ssize_t)sent;
}
#endif
