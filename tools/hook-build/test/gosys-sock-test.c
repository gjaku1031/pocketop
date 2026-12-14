// gosys-sock-test.sh 가 돌리는 프로그램 (pocketop#166). 훅이 정적 Go 프로그램에 넣는 코드(gosys.c)를 훅 파일에서 꺼내, Go 없이 직접 부른다.
// Go 프로그램은 모든 시스템 콜을 이 코드를 거쳐 한다. 여기서는 go() 가 그 자리다.
//   gosys-sock-test <libddnatv-hook.so> <rootfs> <판>
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>

// 상류의 gosys_abi.h 가운데 쓰는 것
struct hdr { char magic[8]; uint32_t version, flags; int64_t scratch_rel; uint32_t root_len, ldso_len, hook_len, libs_len, runner_len, reserved; char root[448]; };
enum { THUNKS = 0xb30, SCRATCH = 1024 + 64 * 32768, TRAILER = 64, UPSTREAM_SIZE = 9216 };

typedef long (*entry_fn)(long, long, long, long, long, long, long, long);
static entry_fn entry;
static const char *root;
static int bad;

static long go(long nr, long a, long b, long c, long d, long e, long f) { return entry(a, b, c, d, e, f, 0, nr); }

static void load(const char *so) {
    int fd = open(so, O_RDONLY);
    struct stat st;
    if (fd < 0 || fstat(fd, &st)) { perror(so); exit(2); }
    const char *all = mmap(NULL, (size_t)st.st_size, PROT_READ, MAP_PRIVATE, fd, 0);
    const char *end = all + st.st_size, *from = NULL, *to = NULL;
    // 이름표는 훅의 코드 안에도 따로 있다: 판 번호가 뒤따르는 것이 진짜다
    for (const char *p = all; (p = memmem(p, (size_t)(end - p), "CXGOSYS1", 8)); p++) {
        const char *t = memmem(p, (size_t)(end - p), "CXGOEND1", 8);
        uint32_t v, w;
        if (!t || t - p > 65536 || t - p < THUNKS) continue;
        memcpy(&v, p + 8, 4); memcpy(&w, t + 8, 4);
        if (v && v < 1000 && v == w) { from = p; to = t + TRAILER; break; }
    }
    if (!from) { puts("훅에서 Go 코드를 찾지 못함"); exit(2); }
    size_t size = (size_t)(to - from), room = (size + 4095) & ~4095ul;
    char *at = mmap(NULL, room + SCRATCH, PROT_READ | PROT_WRITE | PROT_EXEC, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (at == MAP_FAILED) { perror("mmap"); exit(2); }
    memcpy(at, from, size);
    struct hdr *h = (struct hdr *)at;
    h->scratch_rel = (int64_t)room;
    h->root_len = (uint32_t)strlen(root);
    strcpy(h->root, root);
    __builtin___clear_cache(at, at + size);
    size_t off = THUNKS; // 잇는 코드의 자리는 비어 있고, 그다음이 들어가는 곳이다
    while (off < size && *(uint32_t *)(at + off) == 0) off += 4;
    entry = (entry_fn)(at + off);
    printf("     (넣는 코드 %zu바이트, 판 %u)\n", size, h->version);
    if (size > UPSTREAM_SIZE) { puts("FAIL 상류의 것보다 크다"); bad = 1; }
}

static const char *say(long r) { return r >= 0 ? "ok" : strerrorname_np((int)-r); }
static void want(const char *what, long r, const char *expect) {
    if (strcmp(say(r), expect) == 0) { printf("ok   %s\n", what); return; }
    printf("FAIL %s: %s, 바라는 답 %s\n", what, say(r), expect); bad = 1;
}

static struct sockaddr_un name_of(const char *p) { struct sockaddr_un a = { .sun_family = AF_UNIX }; strncpy(a.sun_path, p, sizeof(a.sun_path) - 1); return a; }
static long gbind(int fd, const char *p) { struct sockaddr_un a = name_of(p); return go(__NR_bind, fd, (long)&a, sizeof(a), 0, 0, 0); }
static long gconnect(const char *p) {
    int fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0); struct sockaddr_un a = name_of(p);
    long r = go(__NR_connect, fd, (long)&a, sizeof(a), 0, 0, 0); close(fd); return r;
}
static long serve(const char *p, int *fd) { *fd = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0); long r = gbind(*fd, p); if (r == 0) listen(*fd, 8); return r; }
static long try_serve(const char *p) { int fd; long r = serve(p, &fd); close(fd); return r; }
static void die(const char *p) { pid_t pid = fork(); if (!pid) { int fd; serve(p, &fd); raise(SIGKILL); } waitpid(pid, NULL, 0); }
static long gunlink(const char *p) { return go(__NR_unlinkat, AT_FDCWD, (long)p, 0, 0, 0, 0); }

static char host[400], hashed[108]; // 진짜 경로, 해시한 이름
static void names(const char *p) {
    snprintf(host, sizeof(host), "%s%s", root, p);
    unsigned long long h = 14695981039346656037ULL;
    for (const char *c = host; *c; c++) h = (h ^ (unsigned char)*c) * 1099511628211ULL;
    snprintf(hashed, sizeof(hashed), "%s/tmp/.ctx_sock_%016llx", root, h);
}

static void datagrams(const char *what, const char *p, const char *q) {
    char label[200], got[8] = "";
    int s = socket(AF_UNIX, SOCK_DGRAM, 0), c = socket(AF_UNIX, SOCK_DGRAM, 0);
    struct sockaddr_un a = name_of(p), from; socklen_t len = sizeof(from);
    struct iovec iov = { "hey", 3 };
    struct msghdr m = { .msg_name = &a, .msg_namelen = sizeof(a), .msg_iov = &iov, .msg_iovlen = 1 }, copy = m;
#define SAY(x) (snprintf(label, sizeof(label), "%s: %s", what, x), label)
    want(SAY("묶기"), gbind(s, p) ?: gbind(c, q), "ok");
    want(SAY("sendto"), go(__NR_sendto, c, (long)"hi", 2, 0, (long)&a, sizeof(a)), "ok");
    want(SAY("sendmsg"), go(__NR_sendmsg, c, (long)&m, 0, 0, 0, 0), "ok");
    want(SAY("프로그램의 msghdr 는 그대로"), memcmp(&m, &copy, sizeof(m)) == 0 ? 0 : -EINVAL, "ok");
    long n = recvfrom(s, got, sizeof(got), MSG_DONTWAIT, (struct sockaddr *)&from, &len);
    want(SAY("받기"), n == 2 && !memcmp(got, "hi", 2) ? 0 : -EBADMSG, "ok");
    want(SAY("받은 주소로 답하기"), go(__NR_sendto, s, (long)"re", 2, 0, (long)&from, len), "ok");
    n = recv(c, got, sizeof(got), MSG_DONTWAIT);
    want(SAY("답 받기"), n == 2 && !memcmp(got, "re", 2) ? 0 : -EBADMSG, "ok");
    close(s);
    want(SAY("닫은 뒤"), go(__NR_sendto, c, (long)"hi", 2, 0, (long)&a, sizeof(a)), "ECONNREFUSED");
    close(c);
}

enum { RACERS = 8 };
static void race(const char *p, int rounds) {
    struct { int go, ready, done; long ret[RACERS]; } *b = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    for (int r = 0; r < rounds; r++) {
        memset(b, 0, sizeof(*b));
        if (r % 2) die(p); else unlink(hashed); // 죽은 소켓이 남은 판과 빈 판
        pid_t pid[RACERS];
        for (int i = 0; i < RACERS; i++) if (!(pid[i] = fork())) {
            int fd = socket(AF_UNIX, SOCK_STREAM, 0);
            __atomic_add_fetch(&b->ready, 1, __ATOMIC_SEQ_CST);
            while (!__atomic_load_n(&b->go, __ATOMIC_SEQ_CST)) { }
            b->ret[i] = gbind(fd, p);
            if (b->ret[i] == 0) listen(fd, 8);
            __atomic_add_fetch(&b->done, 1, __ATOMIC_SEQ_CST);
            pause();
        }
        while (__atomic_load_n(&b->ready, __ATOMIC_SEQ_CST) < RACERS) usleep(100);
        __atomic_store_n(&b->go, 1, __ATOMIC_SEQ_CST);
        while (__atomic_load_n(&b->done, __ATOMIC_SEQ_CST) < RACERS) usleep(100);
        int won = 0, odd = 0;
        for (int i = 0; i < RACERS; i++) { won += b->ret[i] == 0; odd += b->ret[i] && b->ret[i] != -EADDRINUSE; }
        long reach = gconnect(p);
        for (int i = 0; i < RACERS; i++) { kill(pid[i], SIGKILL); waitpid(pid[i], NULL, 0); }
        if (won != 1 || odd || reach) { printf("FAIL 여덟이 한꺼번에: %d번째 판, 묶은 것 %d, 딴 오류 %d, 붙기 %s\n", r, won, odd, say(reach)); bad = 1; return; }
    }
    printf("ok   여덟이 한꺼번에 묶으면 하나만 된다 (%d판)\n", rounds);
}

int main(int argc, char **argv) {
    if (argc < 4) return 2;
    setvbuf(stdout, NULL, _IOLBF, 0);
    root = argv[2];
    load(argv[1]);
    const char *p = "/tmp/OSL_PIPE_1000_SingleOfficeIPC_0123456789abcdef0123456789abcdef", *q = "/tmp/OSL_PIPE_1000_SingleOfficeIPC_0123456789abcdef0123456789client";
    names(p);
    struct stat st;
    int fd, dir = open("/proc/self/fd", O_RDONLY | O_DIRECTORY); close(dir);

    die(p);
    want("강제로 죽으면 해시한 이름에 남는다", lstat(hashed, &st) ? -errno : 0, "ok");
    want("다시 묶인다", serve(p, &fd), "ok");
    want("붙는다", gconnect(p), "ok");
    want("살아 있으면 밀어내지 않는다", try_serve(p), "EADDRINUSE");
    want("밀려나지 않았다", gconnect(p), "ok");
    close(fd);
    fd = socket(AF_UNIX, SOCK_STREAM, 0); unlink(hashed);
    want("묶기", gbind(fd, p), "ok");
    want("묶고 아직 듣지 않는 서버도 밀어내지 않는다", try_serve(p), "EADDRINUSE");
    close(fd); unlink(hashed);

    // 훅이 실린 프로그램의 소켓: 제 이름에 파일이 있고 해시한 이름은 그 링크
    struct sockaddr_un h = name_of(hashed);
    fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (bind(fd, (struct sockaddr *)&h, sizeof(h)) || listen(fd, 8) || rename(hashed, host) || symlink(host, hashed)) { perror("흉내"); return 2; }
    want("훅이 실린 서버에 붙는다", gconnect(p), "ok");
    want("훅이 실린 서버를 밀어내지 않는다", try_serve(p), "EADDRINUSE");
    close(fd);
    want("그것이 죽어도 제 이름의 파일이 있으면 안 된다 (커널과 같다)", try_serve(p), "EADDRINUSE");
    want("그 파일은 그대로다", lstat(host, &st) ? -errno : 0, "ok");
    want("지우기", gunlink(p), "ok");
    want("지웠으면 다시 묶인다", serve(p, &fd), "ok");
    want("그것에 붙는다", gconnect(p), "ok");
    close(fd); unlink(hashed);

    datagrams("짧은 이름", "/tmp/s", "/tmp/c"); datagrams("긴 이름", p, q);
    int in = socket(AF_INET, SOCK_DGRAM, 0);
    unsigned char lo[16] = { 2, 0, 0, 9, 127, 0, 0, 1 };
    // CI 의 가상 머신은 망이 없어 lo 도 꺼져 있다 (ENETUNREACH): 되는지가 아니라 커널에 바로 물은 답과 같은지를 본다
    long plain = sendto(in, "x", 1, 0, (struct sockaddr *)lo, sizeof(lo)) < 0 ? -errno : 0;
    want("인터넷 주소는 그대로", go(__NR_sendto, in, (long)"x", 1, 0, (long)lo, sizeof(lo)), say(plain));
    close(in);
    want("주소 없이 보내면 그대로", go(__NR_sendto, 99, (long)"x", 1, 0, 0, 0), "EBADF");
    int again = open("/proc/self/fd", O_RDONLY | O_DIRECTORY); close(again);
    want("열어 둔 파일이 늘지 않는다", dir == again ? 0 : -EMFILE, "ok");
    race(p, atoi(argv[3]));
    return bad;
}
