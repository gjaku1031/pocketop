// names-test.sh 의 두 쪽 (pocketop/names.c, patches/pocketop-names.patch, 앱 쪽 GuestNames).
//   names-test serve <소켓> <기록 파일>   앱의 소켓 흉내 (훅 없이): glibc nscd 프로토콜 v2 의 GETAI 를 받아 이름에 따라 답한다
//   names-test gai <이름> [4|6]           훅 아래에서 getaddrinfo: "ok 주소…" (정렬) 또는 "err EAI_…", 끝에 걸린 밀리초
//   names-test ghbn <이름>                훅 아래에서 gethostbyname
// 흉내의 답 (이름은 example.com 아래, 주소는 문서용):
//   hit.  → 192.0.2.10, 2001:db8::10     many. → 주소 32개 (31개 IPv4 + 1개 IPv6, 훅의 한도)
//   miss. → 없음 (HOST_NOT_FOUND)         retry. → 잠깐 실패 (TRY_AGAIN)      bad. → 판이 다른 답
//   cut.  → 물음을 읽고 답 없이 닫음       slow. → 10초 동안 답하지 않음 (훅의 기한보다 길게)
//   a…(긴 이름) → 192.0.2.11              그 밖 → 없음
// 받은 물음마다 기록 파일에 "type=<물음> len=<키 길이> nul=<끝이 NUL 인가>" 한 줄 (이름은 적지 않는다).
#define _GNU_SOURCE // EAI_NODATA
#include <arpa/inet.h>
#include <errno.h>
#include <netdb.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

static int read_full(int fd, void *buf, size_t len) {
    unsigned char *p = buf;
    while (len) {
        ssize_t n = read(fd, p, len);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        p += n;
        len -= (size_t)n;
    }
    return 1;
}

static void write_full(int fd, const void *buf, size_t len) {
    const unsigned char *p = buf;
    while (len) {
        ssize_t n = write(fd, p, len);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return;
        p += n;
        len -= (size_t)n;
    }
}

static void reply(int fd, int found, int herr, const unsigned char *addrs, int bytes, const unsigned char *families, int count, int version) {
    int32_t head[6] = {version, found, count, bytes, 0, herr};
    unsigned char out[24 + 16 * 32 + 32];
    memcpy(out, head, sizeof(head));
    memcpy(out + 24, addrs, (size_t)bytes);
    memcpy(out + 24 + bytes, families, (size_t)count);
    write_full(fd, out, 24 + (size_t)bytes + (size_t)count);
}

static void answer(int c, FILE *log) {
    int32_t head[3];
    if (!read_full(c, head, sizeof(head))) return;
    if (head[2] < 1 || head[2] > 4096) return;
    char key[4097];
    if (!read_full(c, key, (size_t)head[2])) return;
    fprintf(log, "type=%d len=%d nul=%d\n", head[1], head[2], key[head[2] - 1] == 0);
    fflush(log);
    key[head[2]] = 0;
    unsigned char addrs[16 * 32], fam[32];
    if (!strcmp(key, "hit.example.com")) {
        unsigned char a4[4] = {192, 0, 2, 10}, a6[16];
        inet_pton(AF_INET6, "2001:db8::10", a6);
        memcpy(addrs, a4, 4);
        memcpy(addrs + 4, a6, 16);
        fam[0] = AF_INET;
        fam[1] = AF_INET6;
        reply(c, 1, 0, addrs, 20, fam, 2, 2);
    } else if (!strcmp(key, "many.example.com")) {
        int bytes = 0;
        for (int i = 0; i < 31; i++) {
            unsigned char a4[4] = {198, 51, 100, (unsigned char)(i + 1)};
            memcpy(addrs + bytes, a4, 4);
            bytes += 4;
            fam[i] = AF_INET;
        }
        inet_pton(AF_INET6, "2001:db8::20", addrs + bytes);
        bytes += 16;
        fam[31] = AF_INET6;
        reply(c, 1, 0, addrs, bytes, fam, 32, 2);
    } else if (!strcmp(key, "retry.example.com")) {
        reply(c, 0, TRY_AGAIN, addrs, 0, fam, 0, 2);
    } else if (!strcmp(key, "bad.example.com")) {
        unsigned char a4[4] = {192, 0, 2, 12};
        memcpy(addrs, a4, 4);
        fam[0] = AF_INET;
        reply(c, 1, 0, addrs, 4, fam, 1, 3);
    } else if (!strcmp(key, "cut.example.com")) {
        return;
    } else if (!strcmp(key, "slow.example.com")) {
        sleep(10);
    } else if (key[0] == 'a' && strlen(key) > 200) {
        unsigned char a4[4] = {192, 0, 2, 11};
        memcpy(addrs, a4, 4);
        fam[0] = AF_INET;
        reply(c, 1, 0, addrs, 4, fam, 1, 2);
    } else {
        reply(c, 0, HOST_NOT_FOUND, addrs, 0, fam, 0, 2);
    }
}

static int serve(const char *path, const char *log_path) {
    FILE *log = fopen(log_path, "a");
    if (!log) { perror(log_path); return 1; }
    signal(SIGCHLD, SIG_IGN);
    signal(SIGPIPE, SIG_IGN);
    int s = socket(AF_UNIX, SOCK_STREAM, 0);
    struct sockaddr_un a = {.sun_family = AF_UNIX};
    if (strlen(path) >= sizeof(a.sun_path)) { fprintf(stderr, "소켓 경로가 너무 김\n"); return 1; }
    strcpy(a.sun_path, path);
    if (bind(s, (struct sockaddr *)&a, sizeof(a)) || listen(s, 16)) { perror("bind"); return 1; }
    printf("ready\n");
    fflush(stdout);
    for (;;) {
        int c = accept(s, NULL, NULL);
        if (c < 0) { if (errno == EINTR) continue; perror("accept"); return 1; }
        pid_t p = fork();
        if (p == 0) { close(s); answer(c, log); close(c); _exit(0); }
        close(c);
    }
}

static long now_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000L + t.tv_nsec / 1000000;
}

static const char *eai(int rc) {
    switch (rc) {
    case EAI_AGAIN: return "EAI_AGAIN";
    case EAI_NONAME: return "EAI_NONAME";
    case EAI_FAIL: return "EAI_FAIL";
    case EAI_NODATA: return "EAI_NODATA";
    case EAI_FAMILY: return "EAI_FAMILY";
    case EAI_SYSTEM: return "EAI_SYSTEM";
    default: return "EAI_OTHER";
    }
}

static int cmp(const void *a, const void *b) { return strcmp(*(char *const *)a, *(char *const *)b); }

static int gai(const char *name, const char *fam) {
    struct addrinfo h = {.ai_socktype = SOCK_STREAM}, *r, *p;
    if (fam) h.ai_family = !strcmp(fam, "6") ? AF_INET6 : AF_INET;
    long t0 = now_ms();
    int rc = getaddrinfo(name, "443", &h, &r);
    long took = now_ms() - t0;
    if (rc) { printf("err %s %ldms\n", eai(rc), took); return 0; }
    char *list[64];
    int n = 0;
    for (p = r; p && n < 64; p = p->ai_next) {
        char b[INET6_ADDRSTRLEN];
        void *ad = p->ai_family == AF_INET ? (void *)&((struct sockaddr_in *)p->ai_addr)->sin_addr
                                           : (void *)&((struct sockaddr_in6 *)p->ai_addr)->sin6_addr;
        list[n++] = strdup(inet_ntop(p->ai_family, ad, b, sizeof(b)));
    }
    freeaddrinfo(r);
    qsort(list, (size_t)n, sizeof(list[0]), cmp);
    printf("ok");
    for (int i = 0; i < n; i++) printf(" %s", list[i]);
    printf(" %ldms\n", took);
    return 0;
}

int main(int argc, char **argv) {
    if (argc >= 4 && !strcmp(argv[1], "serve")) return serve(argv[2], argv[3]);
    if (argc >= 3 && !strcmp(argv[1], "gai")) return gai(argv[2], argc > 3 ? argv[3] : NULL);
    if (argc >= 3 && !strcmp(argv[1], "ghbn")) {
        long t0 = now_ms();
        struct hostent *he = gethostbyname(argv[2]);
        long took = now_ms() - t0;
        if (!he) { printf("err h_errno=%d %ldms\n", h_errno, took); return 0; }
        printf("ok %s %ldms\n", inet_ntoa(*(struct in_addr *)he->h_addr_list[0]), took);
        return 0;
    }
    fprintf(stderr, "usage: names-test serve <socket> <log> | gai <name> [4|6] | ghbn <name>\n");
    return 2;
}
