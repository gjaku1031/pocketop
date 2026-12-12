// 가짜 V4L2 카메라 시험의 앱 흉내 (io.github.gjaku1031.pocketop.camera.CameraFeed 의 소켓 규약, #420). 훅 없이 그냥 돈다.
// 파일 소켓 <경로> 에서 연결마다 스레드 하나: "open <이름>" 에 "size <가로> <세로>", "on" 에 ok·busy·denied 뒤 프레임(머리 + I420)을
// 30fps 로, "off" 에 끝 머리(크기 0). 한 번에 한 연결만 찍는다 (둘째는 busy). 프레임 밝기(Y)는 17..216 을 돌고(검은 0 과 겹치지 않게) 색차는 128.
// 일어난 일은 한 줄씩 <기록 파일> 에 ("ready", "open 이름", "on", "off N", "gone N").
// 모드: denied = 권한 없음, drop=N = N 프레임 뒤 끊음, slow=MS = "on" 에 MS 뒤 답 (카메라를 켜는 데 걸리는 시간 흉내)
// usage: camera-fake-app <소켓 경로> <가로> <세로> <기록 파일> [denied|drop=N|slow=MS]
#define _GNU_SOURCE
#include <poll.h>
#include <stdarg.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

static FILE *logf;
static unsigned W, H, drop_after, slow_ms;
static int denied, owner = -1;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;

static void note(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static void note(const char *fmt, ...) {
    pthread_mutex_lock(&lock);
    va_list ap;
    va_start(ap, fmt);
    vfprintf(logf, fmt, ap);
    va_end(ap);
    fputc('\n', logf);
    fflush(logf);
    pthread_mutex_unlock(&lock);
}

static int read_line(int c, char *line, size_t cap) {
    size_t got = 0;
    while (got < cap - 1) {
        if (read(c, line + got, 1) != 1) return 0;
        if (line[got] == '\n') break;
        got++;
    }
    line[got] = '\0';
    return 1;
}

static void *conn(void *arg) {
    int c = (int)(intptr_t)arg;
    size_t size = (size_t)W * H * 3 / 2;
    unsigned char *frame = malloc(16 + size);
    char line[64];
    while (read_line(c, line, sizeof(line))) {
        if (strncmp(line, "open ", 5) == 0) {
            note("open %s", line + 5);
            dprintf(c, "size %u %u\n", W, H);
        } else if (strcmp(line, "on") == 0) {
            pthread_mutex_lock(&lock);
            int busy = owner >= 0 && owner != c;
            if (!busy && !denied) owner = c;
            pthread_mutex_unlock(&lock);
            if (denied) { dprintf(c, "denied\n"); continue; }
            if (busy) { dprintf(c, "busy\n"); continue; }
            note("on");
            if (slow_ms) usleep(slow_ms * 1000);
            dprintf(c, "ok\n");
            uint32_t head[4] = { 0x4d414344u, W, H, (uint32_t)size };
            memcpy(frame, head, 16);
            memset(frame + 16 + (size_t)W * H, 128, size - (size_t)W * H);
            unsigned sent = 0;
            int off = 0, gone = 0;
            while (!off && !gone) {
                if (drop_after && sent == drop_after) { gone = 1; break; }
                memset(frame + 16, 17 + sent % 200, (size_t)W * H);
                if (send(c, frame, 16 + size, MSG_NOSIGNAL) != (ssize_t)(16 + size)) { gone = 1; break; }
                sent++;
                struct pollfd p = { .fd = c, .events = POLLIN };
                if (poll(&p, 1, 1000 / 30) == 1) {
                    if (!read_line(c, line, sizeof(line))) gone = 1;
                    else if (strcmp(line, "off") == 0) off = 1;
                }
            }
            pthread_mutex_lock(&lock);
            owner = -1;
            pthread_mutex_unlock(&lock);
            if (off) {
                uint32_t end[4] = { 0x4d414344u, W, H, 0 };
                send(c, end, sizeof(end), MSG_NOSIGNAL);
                note("off %u", sent);
            } else {
                note("gone %u", sent);
                break;
            }
        }
    }
    pthread_mutex_lock(&lock);
    if (owner == c) owner = -1;
    pthread_mutex_unlock(&lock);
    close(c);
    free(frame);
    return NULL;
}

int main(int argc, char **argv) {
    if (argc < 5) return 2;
    W = (unsigned)atoi(argv[2]);
    H = (unsigned)atoi(argv[3]);
    if (argc > 5 && strcmp(argv[5], "denied") == 0) denied = 1;
    if (argc > 5 && strncmp(argv[5], "drop=", 5) == 0) drop_after = (unsigned)atoi(argv[5] + 5);
    if (argc > 5 && strncmp(argv[5], "slow=", 5) == 0) slow_ms = (unsigned)atoi(argv[5] + 5);
    logf = fopen(argv[4], "w");
    if (!logf) return 2;
    signal(SIGPIPE, SIG_IGN);
    int s = socket(AF_UNIX, SOCK_STREAM, 0);
    struct sockaddr_un a = { .sun_family = AF_UNIX };
    snprintf(a.sun_path, sizeof(a.sun_path), "%s", argv[1]);
    unlink(argv[1]);
    if (bind(s, (struct sockaddr *)&a, sizeof(a)) < 0 || listen(s, 8) < 0) {
        perror("bind");
        return 2;
    }
    note("ready");
    for (;;) {
        int c = accept(s, NULL, NULL);
        if (c < 0) continue;
        pthread_t t;
        pthread_create(&t, NULL, conn, (void *)(intptr_t)c);
        pthread_detach(t);
    }
}
