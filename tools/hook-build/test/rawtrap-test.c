// 훅의 "직접 부른 경로 시스템 콜 덫"(tools/hook-build/patches/pocketop-308-bun-rawtrap.patch, #308) 시험 프로그램.
// Bun 실행 파일 흉내: PIE 가 아니고, 소유자 "Bun" 인 ELF 노트가 있고, libc 를 거치지 않는 svc 로 경로 시스템 콜을 부른다.
// 빌드·실행은 rawtrap-test.sh 가 한다 (-DNO_NOTE 면 노트가 없는 보통 프로그램).
// 쓰기: rawtrap-test paths | untrapped | exec <프로그램> [인자…] | exec-noenv <프로그램> [인자…]
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef NO_NOTE
__asm__(".pushsection .note.bun,\"a\",%note\n"
        ".balign 4\n"
        ".long 4, 8, 1\n"
        ".asciz \"Bun\"\n"
        ".quad 0\n"
        ".popsection\n");
#endif

// 이 실행 파일의 코드 안에 있는 svc: 덫이 걸리는 자리
static __attribute__((noinline)) long raw(long nr, long a, long b, long c, long d) {
    register long x8 __asm__("x8") = nr, x0 __asm__("x0") = a, x1 __asm__("x1") = b, x2 __asm__("x2") = c, x3 __asm__("x3") = d;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory", "cc");
    return x0;
}

static int g_failed = 0;
static void check(const char *what, long got, long want) {
    if (got == want) return;
    printf("FAIL %s: %ld (바라는 값 %ld)\n", what, got, want);
    g_failed = 1;
}

// 게스트 경로(rootfs 에만 있는 파일)가 직접 부른 호출에서도 rootfs 로 바뀌는지
static void *paths(void *who) {
    char buf[64] = {0};
    errno = 1234;
    long fd = raw(SYS_openat, AT_FDCWD, (long)"/rawtrap-only/marker", O_RDONLY | O_CLOEXEC, 0);
    if (fd < 0) { check("openat 게스트 경로", fd, 0); return who; }
    check("read", raw(SYS_read, fd, (long)buf, sizeof(buf) - 1, 0), 8);
    check("내용", strcmp(buf, "in-root\n"), 0);
    raw(SYS_close, fd, 0, 0, 0);

    struct stat st;
    memset(&st, 0, sizeof(st));
    check("newfstatat", raw(SYS_newfstatat, AT_FDCWD, (long)"/rawtrap-only/marker", (long)&st, 0), 0);
    check("st_size", st.st_size, 8);
    check("faccessat", raw(SYS_faccessat, AT_FDCWD, (long)"/rawtrap-only/marker", R_OK, 0), 0);
    check("faccessat2", raw(439, AT_FDCWD, (long)"/rawtrap-only/marker", F_OK, 0), 0);
    check("없는 파일 openat", raw(SYS_openat, AT_FDCWD, (long)"/rawtrap-only/none", O_RDONLY, 0), -ENOENT);
    check("없는 파일 newfstatat", raw(SYS_newfstatat, AT_FDCWD, (long)"/rawtrap-only/none", (long)&st, 0), -ENOENT);
    check("없는 파일 faccessat", raw(SYS_faccessat, AT_FDCWD, (long)"/rawtrap-only/none", F_OK, 0), -ENOENT);
    check("경로 NULL", raw(SYS_openat, AT_FDCWD, 0, O_RDONLY, 0), -EFAULT);
    struct { unsigned long long flags, mode, resolve; } how = { O_RDONLY, 0, 0 };
    check("openat2", raw(437, AT_FDCWD, (long)"/rawtrap-only/marker", (long)&how, sizeof(how)), -ENOSYS);

    // 만들기(mode 인자)와 dirfd 기준 상대 경로
    char name[64];
    snprintf(name, sizeof(name), "/rawtrap-only/made-%s", (const char *)who);
    fd = raw(SYS_openat, AT_FDCWD, (long)name, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0640);
    if (fd < 0) check("openat O_CREAT", fd, 0);
    else {
        check("write", raw(SYS_write, fd, (long)"made\n", 5, 0), 5);
        raw(SYS_close, fd, 0, 0, 0);
    }
    long dir = raw(SYS_openat, AT_FDCWD, (long)"/rawtrap-only", O_RDONLY | O_DIRECTORY | O_CLOEXEC, 0);
    if (dir < 0) check("openat 폴더", dir, 0);
    else {
        check("dirfd 상대 newfstatat", raw(SYS_newfstatat, dir, (long)(name + 14), (long)&st, 0), 0);
        check("만든 파일 mode", st.st_mode & 0777, 0640);
        raw(SYS_close, dir, 0, 0, 0);
    }
    check("errno 그대로", errno, 1234);
    return who;
}

int main(int argc, char **argv) {
    const char *mode = argc > 1 ? argv[1] : "";
    if (!strcmp(mode, "paths")) {
        paths((void *)"main");
        pthread_t t;
        pthread_create(&t, NULL, paths, (void *)"thread");
        pthread_join(t, NULL);
        // 범위 밖(libc 안의 svc)은 걸리지 않고, 훅 래퍼가 평소대로 바꾼다
        check("libc access", access("/rawtrap-only/marker", R_OK), 0);
    } else if (!strcmp(mode, "untrapped")) {
        // 덫이 없으면 직접 부른 호출은 게스트 경로 그대로 커널에 간다: 호스트에 없는 파일
        check("덫 없는 openat", raw(SYS_openat, AT_FDCWD, (long)"/rawtrap-only/marker", O_RDONLY, 0), -ENOENT);
        check("libc access", access("/rawtrap-only/marker", R_OK), 0);
    } else if ((!strcmp(mode, "exec") || !strcmp(mode, "exec-noenv")) && argc > 2) {
        char *none[] = { NULL };
        if (mode[4]) execve(argv[2], argv + 2, none); // 환경을 비워도 훅이 덫 범위를 다시 넘기는지
        else execv(argv[2], argv + 2);
        printf("exec 실패 errno=%d\n", errno);
        return 126;
    } else {
        fprintf(stderr, "쓰기: %s paths | untrapped | exec[-noenv] <프로그램> [인자…]\n", argv[0]);
        return 2;
    }
    puts(g_failed ? "FAILED" : "ok");
    return g_failed;
}
