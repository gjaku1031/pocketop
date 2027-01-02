/* 카메라의 장 보내기(../camera_send.h)의 시험: 막힌 게스트, 끊긴 게스트, 반만 받는 게스트.
 * 막히는 소켓(SO_SNDTIMEO)과 막히지 않는 소켓(가상 머신의 것, O_NONBLOCK) 둘 다로 돈다. tools/ci/native-test.sh 가 부른다 */
#include "../camera_send.h"
#include <assert.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/time.h>
#include <unistd.h>

#define FRAME (16 + 1280 * 720 * 3 / 2)
static uint8_t frame[FRAME], got[FRAME];

static void open_pair(int s[2], int nonblock) {
    assert(!socketpair(AF_UNIX, SOCK_STREAM, 0, s));
    struct timeval limit = {.tv_usec = 300000}; /* 앱은 2초 */
    if (nonblock) assert(!fcntl(s[0], F_SETFL, O_NONBLOCK));
    else assert(!setsockopt(s[0], SOL_SOCKET, SO_SNDTIMEO, &limit, sizeof(limit)));
}

struct reader { int fd; size_t want; int pause_us; };

static void *read_some(void *arg) {
    struct reader *r = arg;
    size_t n = 0;
    while (n < r->want) {
        if (r->pause_us) usleep(r->pause_us);
        size_t most = r->pause_us ? 65536 : r->want - n;
        ssize_t k = read(r->fd, got + n, most < r->want - n ? most : r->want - n);
        assert(k > 0);
        n += (size_t)k;
    }
    return NULL;
}

/* 읽는 게스트. 늦게 조금씩 읽으면 여러 번에 나눠 가지만(기계가 느리면 한도를 넘는다) 이어 붙인 것은 같다 */
static void whole(int nonblock, int pause_us) {
    int s[2];
    pthread_t t;
    open_pair(s, nonblock);
    struct reader r = {s[1], FRAME, pause_us};
    memset(got, 0, sizeof(got));
    pthread_create(&t, NULL, read_some, &r);
    for (size_t sent = 0; sent < FRAME;) {
        ssize_t n = pocketopcam_send(s[0], frame + sent, FRAME - sent, nonblock);
        assert(n >= 0);
        sent += (size_t)n;
    }
    pthread_join(t, NULL);
    assert(!memcmp(frame, got, FRAME));
    close(s[0]); close(s[1]);
}

/* 막힌 게스트: 한도만큼만 서고, 간 만큼을 말하고, 나머지를 이어 보내면 한 장이 온전하다 */
static void stalled_then_wakes(int nonblock) {
    int s[2];
    pthread_t t;
    open_pair(s, nonblock);
    long start = pocketopcam_ms();
    ssize_t n = pocketopcam_send(s[0], frame, FRAME, nonblock);
    long took = pocketopcam_ms() - start;
    assert(n > 0 && n < FRAME);
    assert(took >= 90 && took < 2000);
    assert(pocketopcam_send(s[0], frame + n, FRAME - (size_t)n, nonblock) == 0);
    struct reader r = {s[1], FRAME, 0};
    memset(got, 0, sizeof(got));
    pthread_create(&t, NULL, read_some, &r);
    assert(pocketopcam_send(s[0], frame + n, FRAME - (size_t)n, nonblock) == FRAME - n);
    pthread_join(t, NULL);
    assert(!memcmp(frame, got, FRAME));
    close(s[0]); close(s[1]);
}

static void *read_half_and_close(void *arg) {
    int fd = *(int *)arg;
    struct reader r = {fd, FRAME / 2, 0};
    read_some(&r);
    close(fd);
    return NULL;
}

/* 반만 읽고 끊긴 게스트. 이미 끊긴 게스트에 또 보내도 SIGPIPE 로 죽지 않는다 */
static void gone(int nonblock) {
    int s[2];
    pthread_t t;
    open_pair(s, nonblock);
    pthread_create(&t, NULL, read_half_and_close, &s[1]);
    ssize_t n = pocketopcam_send(s[0], frame, FRAME, nonblock);
    pthread_join(t, NULL);
    assert(n == -EPIPE || n == -ECONNRESET);
    assert(pocketopcam_send(s[0], frame, FRAME, nonblock) == -EPIPE);
    close(s[0]);
}

int main(void) {
    for (size_t i = 0; i < FRAME; i++) frame[i] = (uint8_t)(i * 31 + i / 997);
    for (int nonblock = 0; nonblock < 2; nonblock++) {
        whole(nonblock, 0);
        whole(nonblock, 1000);
        stalled_then_wakes(nonblock);
        gone(nonblock);
    }
    printf("camera_send_test: 통과\n");
    return 0;
}
