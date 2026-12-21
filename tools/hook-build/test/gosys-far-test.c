// gosys-far-test.sh 의 도우미. 가상 머신에는 python3 가 없어 파일 다루기도 여기서 한다.
//   gosys-far-test exec <프로그램> [인자…]   훅이 실린 부모로서 띄운다 (훅의 execve 가 정적 Go 프로그램을 고친 뒤 띄운다)
//   gosys-far-test gap <ELF>                 두 PT_LOAD 사이 파일 빈틈 가운데 가장 큰 것: "<시작> <길이>"
//   gosys-far-test pad <ELF> <시작> <바이트> 빈틈 앞에 다른 데이터(섹션 헤더 흉내)를 쓴다. 섞인 0 도 있다 (Cortex 의 시험과 같은 꼴)
#define _GNU_SOURCE
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

static int die(const char *what) {
    perror(what);
    return 2;
}

// 가장 큰 빈틈. 모두 0 이어야 한다 (다른 데이터를 쓰기 전의 꼴)
static int gap(const char *path) {
    int fd = open(path, O_RDONLY);
    if (fd < 0) return die(path);
    unsigned char eh[64];
    if (pread(fd, eh, 64, 0) != 64) return die("ELF 머리");
    uint64_t phoff;
    uint16_t phentsize, phnum;
    memcpy(&phoff, eh + 32, 8);
    memcpy(&phentsize, eh + 54, 2);
    memcpy(&phnum, eh + 56, 2);
    struct { uint64_t va, off, fsz; } seg[16];
    int n = 0;
    for (int i = 0; i < phnum && n < 16; i++) {
        unsigned char e[56];
        if (pread(fd, e, 56, (off_t)(phoff + (uint64_t)i * phentsize)) != 56) return die("프로그램 머리");
        uint32_t type;
        memcpy(&type, e, 4);
        if (type != 1) continue;
        memcpy(&seg[n].off, e + 8, 8);
        memcpy(&seg[n].va, e + 16, 8);
        memcpy(&seg[n].fsz, e + 32, 8);
        n++;
    }
    for (int i = 1; i < n; i++) // 주소 차례로
        for (int k = i; k > 0 && seg[k - 1].va > seg[k].va; k--) {
            __typeof__(seg[0]) x = seg[k];
            seg[k] = seg[k - 1];
            seg[k - 1] = x;
        }
    uint64_t best = 0, start = 0;
    for (int i = 0; i + 1 < n; i++) {
        uint64_t from = seg[i].off + seg[i].fsz;
        if (seg[i + 1].off > from && seg[i + 1].off - from > best) {
            best = seg[i + 1].off - from;
            start = from;
        }
    }
    if (best == 0) {
        fprintf(stderr, "%s: 세그먼트 사이 빈틈이 없다\n", path);
        return 1;
    }
    unsigned char *buf = malloc(best);
    if (!buf || pread(fd, buf, best, (off_t)start) != (ssize_t)best) return die("빈틈 읽기");
    for (uint64_t i = 0; i < best; i++)
        if (buf[i]) {
            fprintf(stderr, "%s: 빈틈이 0 이 아니다 (+%llu)\n", path, (unsigned long long)i);
            return 1;
        }
    printf("%llu %llu\n", (unsigned long long)start, (unsigned long long)best);
    return 0;
}

static int pad(const char *path, uint64_t start, uint64_t len) {
    int fd = open(path, O_WRONLY);
    if (fd < 0) return die(path);
    unsigned char *buf = malloc(len);
    if (!buf) return die("malloc");
    for (uint64_t i = 0; i < len; i++) buf[i] = i % 5 == 3 ? 0 : (unsigned char)((i * 7 + 1) % 251 + 1);
    buf[len - 1] = 0x5a; // 끝 바이트는 0 이 아니다: 넣는 코드는 그 뒤에서 시작해야 한다
    if (pwrite(fd, buf, len, (off_t)start) != (ssize_t)len) return die("쓰기");
    return close(fd) == 0 ? 0 : die("닫기");
}

int main(int argc, char **argv) {
    if (argc >= 3 && strcmp(argv[1], "exec") == 0) {
        fflush(stdout);
        execv(argv[2], argv + 2);
        return die(argv[2]);
    }
    if (argc == 3 && strcmp(argv[1], "gap") == 0) return gap(argv[2]);
    if (argc == 5 && strcmp(argv[1], "pad") == 0) return pad(argv[2], strtoull(argv[3], NULL, 0), strtoull(argv[4], NULL, 0));
    fprintf(stderr, "usage: %s exec <프로그램> [인자…] | gap <ELF> | pad <ELF> <시작> <바이트>\n", argv[0]);
    return 2;
}
