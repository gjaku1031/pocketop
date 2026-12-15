// long-sock-test.sh 가 훅 아래에서 돌리는 프로그램 (pocketop#165). 유닉스 소켓의 이름을 프로그램이 하는 차례대로 다룬다.
//   same <폴더> <이름>    결과를 한 줄씩 적는다. 짧은 이름과 긴 이름으로 돌린 글이 같아야 한다 (이름은 적지 않는다)
//   office <이름> [hold]  LibreOffice 가 하나만 뜨게 하는 차례 (sal 의 osl_createPipe). 되면 "opened", 이미 떠 있으면 "running". hold 면 죽을 때까지 쥔다
//   alias <이름> <어떻게> 옛 훅과 Go 프로그램이 하는 대로 /tmp/.ctx_sock_<해시> 에 바로 묶는다. 어떻게: listen | bound(listen 전) | connect
//   bind <이름>           묶기만 해 본다
//   unlink <이름>         지워 본다
//   race-bind <이름> <판> 여럿이 한꺼번에 묶는다: 하나만 되고 그 하나에 붙을 수 있다
//   race-unlink <이름> <판>  묶는 것과 지우는 것을 한꺼번에: 지웠다고 답했으면 없고, 없다고 답했으면 붙을 수 있다
//   race-kill <이름> <판> 묶고 지우기를 되풀이하는 것을 아무 때나 죽인다: 그 뒤에 LibreOffice 의 차례가 늘 된다
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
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

static const char *err(int ret) { return ret >= 0 ? "ok" : strerrorname_np(errno); }

static struct sockaddr_un name_of(const char *path) {
    struct sockaddr_un a = { .sun_family = AF_UNIX };
    if (strlen(path) >= sizeof(a.sun_path)) { fprintf(stderr, "이름이 너무 길다: %s\n", path); exit(2); }
    strcpy(a.sun_path, path);
    return a;
}

static int sock(int type) { return socket(AF_UNIX, type | SOCK_CLOEXEC, 0); }
static int do_bind(int fd, const char *path) { struct sockaddr_un a = name_of(path); return bind(fd, (struct sockaddr *)&a, sizeof(a)); }
static int do_connect(int type, const char *path) {
    int fd = sock(type), saved;
    struct sockaddr_un a = name_of(path);
    int ret = connect(fd, (struct sockaddr *)&a, sizeof(a));
    saved = errno; close(fd); errno = saved;
    return ret;
}
// how: 0 sendto, 1 sendmsg, 2 sendmsg 에 보낸 쪽의 신원도 (훅이 다른 까닭으로 고쳐 쓰는 메시지와 겹친다)
static int send_to(int fd, const char *path, int how) {
    struct sockaddr_un a = name_of(path);
    if (how == 0) return (int)sendto(fd, "hi", 2, 0, (struct sockaddr *)&a, sizeof(a));
    char ctrl[CMSG_SPACE(sizeof(struct ucred))] __attribute__((aligned(8))) = {0};
    struct iovec iov = { "hey", 3 };
    struct msghdr m = { .msg_name = &a, .msg_namelen = sizeof(a), .msg_iov = &iov, .msg_iovlen = 1 };
    if (how == 2) {
        m.msg_control = ctrl; m.msg_controllen = sizeof(ctrl);
        struct cmsghdr *c = CMSG_FIRSTHDR(&m);
        c->cmsg_level = SOL_SOCKET; c->cmsg_type = SCM_CREDENTIALS; c->cmsg_len = CMSG_LEN(sizeof(struct ucred));
        struct ucred me = { getpid(), getuid(), getgid() };
        memcpy(CMSG_DATA(c), &me, sizeof(me));
    }
    return (int)sendmsg(fd, &m, 0);
}
static int serve(const char *path) { // 묶고 듣는다. 실패하면 -1
    int fd = sock(SOCK_STREAM), saved;
    if (do_bind(fd, path) == 0 && listen(fd, 64) == 0) return fd;
    saved = errno; close(fd); errno = saved;
    return -1;
}

// 묶은 채 강제로 죽은 프로그램
static void dead_server(const char *path) {
    int p[2]; char c;
    if (pipe(p)) exit(2);
    pid_t pid = fork();
    if (!pid) { if (serve(path) < 0) perror("dead_server"); (void)!write(p[1], "", 1); pause(); }
    (void)!read(p[0], &c, 1);
    kill(pid, SIGKILL); waitpid(pid, NULL, 0); close(p[0]); close(p[1]);
}

static void show_stat(const char *what, const char *path, int nofollow) {
    struct stat st;
    int ret = nofollow ? lstat(path, &st) : stat(path, &st);
    if (ret) printf("%s: %s\n", what, err(ret));
    else printf("%s: %s %o\n", what, S_ISSOCK(st.st_mode) ? "소켓" : S_ISLNK(st.st_mode) ? "링크" : "딴것", st.st_mode & 0777);
}
static void show_dir(const char *dir) {
    DIR *d = opendir(dir); struct dirent *e; int n = 0, socks = 0;
    while (d && (e = readdir(d))) if (e->d_name[0] != '.') { n++; socks += e->d_type == DT_SOCK; }
    if (d) closedir(d);
    printf("목록: %d개, 소켓 %d개\n", n, socks);
}

static int same(const char *dir, const char *base) {
    char path[300], other[300], gone[300], notdir[300];
    snprintf(path, sizeof(path), "%s/%s", dir, base);
    snprintf(other, sizeof(other), "%s/%s2", dir, base);
    snprintf(gone, sizeof(gone), "%s/new/%s", dir, base);
    snprintf(notdir, sizeof(notdir), "%s/f/%s", dir, base);
    umask(077);

    printf("# 살아 있는 동안\n");
    show_stat("묶기 전 stat", path, 0);
    printf("묶기 전 지우기: %s\n", err(unlink(path)));
    printf("묶기 전 붙기: %s\n", err(do_connect(SOCK_STREAM, path)));
    int fd = serve(path);
    printf("묶기: %s\n", err(fd));
    show_stat("stat", path, 0); show_stat("lstat", path, 1); show_dir(dir);
    printf("access: %s\n", err(access(path, F_OK)));
    printf("chmod: %s\n", err(chmod(path, 0640))); show_stat("chmod 뒤", path, 0);
    printf("붙기: %s\n", err(do_connect(SOCK_STREAM, path)));
    printf("종류가 다른 붙기: %s\n", err(do_connect(SOCK_DGRAM, path)));
    int fd2 = sock(SOCK_STREAM);
    printf("또 묶기: %s\n", err(do_bind(fd2, path)));
    printf("그래도 붙기: %s\n", err(do_connect(SOCK_STREAM, path)));
    printf("이름 바꾸기: %s\n", err(rename(path, other)));
    printf("새 이름에 붙기: %s\n", err(do_connect(SOCK_STREAM, other)));
    printf("옛 이름에 붙기: %s\n", err(do_connect(SOCK_STREAM, path)));
    printf("비운 이름에 묶기 (앞에서 안 된 그 소켓으로): %s\n", err(do_bind(fd2, path)));
    printf("바꾼 이름은 그대로: %s\n", err(do_connect(SOCK_STREAM, other)));
    printf("지우기: %s\n", err(unlink(path)));
    printf("또 지우기: %s\n", err(unlink(path)));
    show_stat("지운 뒤", path, 0);
    printf("지운 뒤 붙기: %s\n", err(do_connect(SOCK_STREAM, path)));
    printf("바꾼 이름 지우기: %s\n", err(unlink(other)));
    close(fd); close(fd2); show_dir(dir);

    printf("# 강제로 죽은 뒤\n");
    dead_server(path);
    show_stat("stat", path, 0);
    printf("붙기: %s\n", err(do_connect(SOCK_STREAM, path)));
    fd = sock(SOCK_STREAM);
    printf("묶기: %s\n", err(do_bind(fd, path)));
    printf("지우기: %s\n", err(unlink(path)));
    printf("같은 소켓을 묶기: %s\n", err(do_bind(fd, path)));
    printf("remove: %s\n", err(remove(path)));
    close(fd);

    printf("# 폴더째 지운 뒤 (rm -r 처럼 폴더에서 본 이름으로)\n");
    dead_server(path);
    int dfd = open(dir, O_RDONLY | O_DIRECTORY);
    printf("unlinkat: %s\n", err(unlinkat(dfd, base, 0)));
    close(dfd);
    fd = serve(path);
    printf("묶기: %s, 붙기: %s\n", err(fd), err(do_connect(SOCK_STREAM, path)));
    close(fd); unlink(path);

    printf("# 폴더가 없으면\n");
    fd = sock(SOCK_STREAM);
    printf("묶기: %s\n", err(do_bind(fd, gone)));
    *strrchr(gone, '/') = '\0'; mkdir(gone, 0700); gone[strlen(gone)] = '/';
    printf("만들고 다시 묶기: %s\n", err(do_bind(fd, gone)));
    printf("지우기: %s\n", err(unlink(gone)));
    *strrchr(gone, '/') = '\0'; printf("폴더 지우기: %s\n", err(rmdir(gone)));
    close(fd);
    *strrchr(notdir, '/') = '\0'; close(open(notdir, O_CREAT | O_WRONLY, 0600)); notdir[strlen(notdir)] = '/';
    fd = sock(SOCK_STREAM);
    printf("파일 아래에 묶기: %s\n", err(do_bind(fd, notdir)));
    close(fd);
    *strrchr(notdir, '/') = '\0'; unlink(notdir);

    printf("# 소켓이 아닌 파일\n");
    close(open(path, O_CREAT | O_WRONLY, 0600));
    fd = sock(SOCK_STREAM);
    printf("묶기: %s\n", err(do_bind(fd, path)));
    printf("붙기: %s\n", err(do_connect(SOCK_STREAM, path)));
    printf("지우기: %s\n", err(unlink(path)));
    close(fd);

    printf("# ssh 의 이어 쓰기: 임시 이름에 묶고 제 이름으로 잇기\n");
    fd = serve(other);
    printf("묶기: %s, 잇기: %s, 임시 지우기: %s\n", err(fd), err(link(other, path)), err(unlink(other)));
    printf("붙기: %s, 지우기: %s\n", err(do_connect(SOCK_STREAM, path)), err(unlink(path)));
    close(fd);

    printf("# 소켓이 알려 준 이름 (파이썬 asyncio: 끝낼 때 이 이름을 보고 지운다)\n");
    fd = serve(path);
    struct sockaddr_un a = {0}; socklen_t len = sizeof(a); struct stat s1, s2;
    printf("이름 받기: %s\n", err(getsockname(fd, (struct sockaddr *)&a, &len)));
    int both = stat(a.sun_path, &s1) == 0 && stat(path, &s2) == 0;
    printf("같은 파일: %s\n", both && s1.st_ino == s2.st_ino ? "예" : "아니오");
    printf("그 이름에 붙기: %s\n", err(do_connect(SOCK_STREAM, a.sun_path)));
    printf("그 이름 지우기: %s\n", err(unlink(a.sun_path)));
    show_stat("제 이름", path, 0);
    close(fd);

    printf("# 데이터그램\n");
    fd = sock(SOCK_DGRAM);
    printf("묶기: %s, 붙기: %s\n", err(do_bind(fd, path)), err(do_connect(SOCK_DGRAM, path)));
    close(fd);
    printf("닫은 뒤 붙기: %s, 지우기: %s\n", err(do_connect(SOCK_DGRAM, path)), err(unlink(path)));

    printf("# 붙지 않고 보내기 (sendto, sendmsg) 와 받은 주소로 답하기\n");
    printf("없는 곳에: %s, %s\n", err(send_to(sock(SOCK_DGRAM), path, 0)), err(send_to(sock(SOCK_DGRAM), path, 1)));
    fd = sock(SOCK_DGRAM); fd2 = sock(SOCK_DGRAM);
    int on = 1; setsockopt(fd, SOL_SOCKET, SO_PASSCRED, &on, sizeof(on));
    printf("묶기: %s, %s\n", err(do_bind(fd, path)), err(do_bind(fd2, other)));
    for (int how = 0; how < 3; how++) {
        char got[8] = ""; struct sockaddr_un from = {0}; len = sizeof(from);
        printf("보내기 %d: %s", how, err(send_to(fd2, path, how)));
        printf(", 받기: %s", err((int)recvfrom(fd, got, sizeof(got) - 1, MSG_DONTWAIT, (struct sockaddr *)&from, &len)));
        printf(" '%s', 답하기: %s", got, err((int)sendto(fd, "re", 2, 0, (struct sockaddr *)&from, len)));
        printf(", 답 받기: %s\n", err((int)recv(fd2, got, sizeof(got), MSG_DONTWAIT)));
    }
    int before = dup(fd); close(before);
    for (int i = 0; i < 50; i++) { send_to(fd2, path, i % 3); recv(fd, &on, sizeof(on), MSG_DONTWAIT); }
    int after = dup(fd); close(after);
    printf("열어 둔 파일이 늘지 않음: %s\n", before == after ? "예" : "아니오");
    close(fd);
    printf("닫은 뒤: %s, %s\n", err(send_to(fd2, path, 0)), err(send_to(fd2, path, 1)));
    char link_name[300]; snprintf(link_name, sizeof(link_name), "%s/l", dir);
    unlink(path); fd = sock(SOCK_DGRAM); do_bind(fd, path);
    printf("링크로: %s, %s\n", err(symlink(path, link_name)), err(send_to(fd2, link_name, 0)));
    struct sockaddr_un hidden = { .sun_family = AF_UNIX }; // 이름이 \0 으로 시작하는 소켓은 그대로
    snprintf(hidden.sun_path + 1, sizeof(hidden.sun_path) - 1, "pocketop-166-%d", (int)getpid());
    int fd3 = sock(SOCK_DGRAM); bind(fd3, (struct sockaddr *)&hidden, sizeof(hidden));
    printf("파일이 아닌 이름으로: %s\n", err((int)sendto(fd2, "x", 1, 0, (struct sockaddr *)&hidden, sizeof(hidden))));
    close(fd); close(fd2); close(fd3); unlink(link_name); unlink(path); unlink(other);
    show_dir(dir);
    return 0;
}

// 되면 fd, 이미 떠 있으면 -2, 못 열면 -1
static int office(const char *path) {
    struct stat st;
    if (stat(path, &st) == 0 && S_ISSOCK(st.st_mode)) {
        if (do_connect(SOCK_STREAM, path) == 0) return -2;
        unlink(path);
    }
    return serve(path);
}

// 훅을 거치지 않고 해시한 이름으로 (gosys.c 와 같은 셈)
static struct sockaddr_un alias_of(const char *path) {
    const char *root = getenv("DDNATV_ROOT");
    char full[4096];
    snprintf(full, sizeof(full), "%s%s", root, path);
    unsigned long long h = 14695981039346656037ULL;
    for (const char *p = full; *p; p++) h = (h ^ (unsigned char)*p) * 1099511628211ULL;
    struct sockaddr_un a = { .sun_family = AF_UNIX };
    snprintf(a.sun_path, sizeof(a.sun_path), "%s/tmp/.ctx_sock_%016llx", root, h);
    return a;
}
static long raw3(long nr, long a, long b, long c) {
    register long x8 __asm__("x8") = nr, x0 __asm__("x0") = a, x1 __asm__("x1") = b, x2 __asm__("x2") = c;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    if (x0 < 0) { errno = (int)-x0; return -1; }
    return x0;
}

static void hold(void) { printf("%d\n", (int)getpid()); pause(); } // 둘째 줄에 pid

// 되면 0, 아니면 첫 실패를 적고 1
#define FAIL(...) do { printf(__VA_ARGS__); putchar('\n'); return 1; } while (0)
enum { RACERS = 8 };
struct board { int go, ready, done; int ret[RACERS], err[RACERS]; };

static int race_bind(const char *path, int rounds) {
    struct board *b = mmap(NULL, sizeof(*b), PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    struct sockaddr_un alias = alias_of(path);
    for (int r = 0; r < rounds; r++) {
        memset(b, 0, sizeof(*b));
        // 세 가지로 시작한다: 아무것도 없음, 옛 훅이 남긴 죽은 소켓, 이름은 지워지고 남은 해시 이름
        if (r % 3 == 1) { int fd = sock(SOCK_STREAM); raw3(__NR_bind, fd, (long)&alias, sizeof(alias)); close(fd); }
        if (r % 3 == 2) { dead_server(path); char dir[300]; strcpy(dir, path); char *s = strrchr(dir, '/'); *s = 0;
            int d = open(dir, O_RDONLY | O_DIRECTORY); unlinkat(d, s + 1, 0); close(d); }
        pid_t pid[RACERS];
        for (int i = 0; i < RACERS; i++) if (!(pid[i] = fork())) {
            int fd = sock(SOCK_STREAM);
            __atomic_add_fetch(&b->ready, 1, __ATOMIC_SEQ_CST);
            while (!__atomic_load_n(&b->go, __ATOMIC_SEQ_CST)) { }
            b->ret[i] = do_bind(fd, path); b->err[i] = errno;
            if (b->ret[i] == 0) listen(fd, 8);
            __atomic_add_fetch(&b->done, 1, __ATOMIC_SEQ_CST);
            pause();
        }
        while (__atomic_load_n(&b->ready, __ATOMIC_SEQ_CST) < RACERS) usleep(100);
        __atomic_store_n(&b->go, 1, __ATOMIC_SEQ_CST);
        while (__atomic_load_n(&b->done, __ATOMIC_SEQ_CST) < RACERS) usleep(100);
        int won = 0, odd = 0;
        for (int i = 0; i < RACERS; i++) { won += b->ret[i] == 0; odd += b->ret[i] && b->err[i] != EADDRINUSE; }
        int reach = do_connect(SOCK_STREAM, path), reach_err = errno;
        for (int i = 0; i < RACERS; i++) { kill(pid[i], SIGKILL); waitpid(pid[i], NULL, 0); }
        unlink(path);
        if (won != 1 || odd || reach) FAIL("%d번째 판: 묶은 것 %d개, 딴 오류 %d개, 붙기 %s", r, won, odd, reach ? strerrorname_np(reach_err) : "ok");
    }
    return 0;
}

static int race_unlink(const char *path, int rounds) {
    struct board *b = mmap(NULL, sizeof(*b), PROT_READ | PROT_WRITE, MAP_SHARED | MAP_ANONYMOUS, -1, 0);
    struct sockaddr_un alias = alias_of(path);
    int removed = 0;
    for (int r = 0; r < rounds; r++) {
        memset(b, 0, sizeof(*b));
        int fd = sock(SOCK_STREAM);
        pid_t pid = fork();
        if (!pid) {
            b->ready = 1;
            while (!__atomic_load_n(&b->go, __ATOMIC_SEQ_CST)) { }
            for (int spin = r % 50 * 400; spin > 0; spin--) __asm__ volatile("" ::: "memory");
            b->ret[0] = unlink(path); b->err[0] = errno;
            _exit(0);
        }
        while (!__atomic_load_n(&b->ready, __ATOMIC_SEQ_CST)) usleep(50);
        __atomic_store_n(&b->go, 1, __ATOMIC_SEQ_CST);
        int bound = do_bind(fd, path), bound_err = errno;
        listen(fd, 8);
        waitpid(pid, NULL, 0);
        int reach = do_connect(SOCK_STREAM, path), reach_err = errno;
        int afd = sock(SOCK_STREAM), alias_ok = raw3(__NR_connect, afd, (long)&alias, sizeof(alias)) == 0;
        close(afd); close(fd); unlink(path);
        if (reach == 0 && !alias_ok) FAIL("%d번째 판: 제 이름에는 붙는데 해시한 이름으로는 못 붙음", r);
        if (bound) FAIL("%d번째 판: 묶기 %s", r, strerrorname_np(bound_err));
        removed += b->ret[0] == 0;
        if (b->ret[0] == 0 ? reach == 0 || reach_err != ENOENT : reach != 0)
            FAIL("%d번째 판: 지우기 %s 인데 붙기 %s", r, b->ret[0] ? strerrorname_np(b->err[0]) : "ok", reach ? strerrorname_np(reach_err) : "ok");
    }
    fprintf(stderr, "     (%d판 가운데 지우기가 이긴 판 %d)\n", rounds, removed);
    return 0;
}

static int race_kill(const char *path, int rounds) {
    unsigned seed = 165;
    for (int r = 0; r < rounds; r++) {
        pid_t pid = fork();
        if (!pid) for (;;) { int fd = serve(path); unlink(path); close(fd); }
        usleep(200 + rand_r(&seed) % 3000);
        kill(pid, SIGKILL); waitpid(pid, NULL, 0);
        int fd = office(path);
        if (fd < 0) FAIL("%d번째 판: 다시 열기 %s", r, fd == -2 ? "이미 떠 있다고 봄" : strerrorname_np(errno));
        if (do_connect(SOCK_STREAM, path)) FAIL("%d번째 판: 다시 연 것에 붙기 %s", r, strerrorname_np(errno));
        close(fd); unlink(path);
    }
    return 0;
}

int main(int argc, char **argv) {
    if (argc < 3) return 2;
    setvbuf(stdout, NULL, _IOLBF, 0);
    const char *what = argv[1], *path = argv[2], *how = argc > 3 ? argv[3] : "";
    if (!strcmp(what, "same")) return same(path, how);
    if (!strcmp(what, "office")) {
        int fd = office(path);
        puts(fd >= 0 ? "opened" : fd == -2 ? "running" : strerrorname_np(errno));
        if (fd >= 0 && !strcmp(how, "hold")) hold();
        return 0;
    }
    if (!strcmp(what, "bind")) { puts(err(do_bind(sock(SOCK_STREAM), path))); return 0; }
    if (!strcmp(what, "connect")) { puts(err(do_connect(SOCK_STREAM, path))); return 0; }
    if (!strcmp(what, "unlink")) { puts(err(unlink(path))); return 0; }
    if (!strcmp(what, "alias")) {
        struct sockaddr_un a = alias_of(path);
        int fd = sock(SOCK_STREAM);
        puts(err((int)raw3(!strcmp(how, "connect") ? __NR_connect : __NR_bind, fd, (long)&a, sizeof(a))));
        if (!strcmp(how, "connect")) return 0;
        if (!strcmp(how, "listen")) listen(fd, 8);
        hold();
    }
    if (!strcmp(what, "race-bind")) return race_bind(path, atoi(how));
    if (!strcmp(what, "race-unlink")) return race_unlink(path, atoi(how));
    if (!strcmp(what, "race-kill")) return race_kill(path, atoi(how));
    return 2;
}
