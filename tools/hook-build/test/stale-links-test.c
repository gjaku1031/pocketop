// 흉내 낸 하드 링크의 표가 바쁘거나 틀렸을 때도 훅이 맞게 답하는지 (docs/UPSTREAM.md U-28, 훅 아래에서 돌린다. 링크를 막은 채로).
// 표의 꼴은 상류 hook/hardlinks.c: 머리 64바이트(magic, version, seq, used, deleted)와 칸 64바이트. 파일을 직접 고쳐 꾸미므로 우연에 기대지 않는다.
// usage: stale-links-test storm <프로세스> <횟수>   여럿이 저마다 링크를 만들고 보고 지운다. 링크의 수가 틀린 적이 없어야 한다
//        stale-links-test writing                   다른 프로세스가 쓰는 동안(0.3초) 물어도 기다려서 맞게 답한다
//        stale-links-test died                      쓰다 죽은 프로세스가 seq 를 홀수로 남겼어도 답하고 짝수로 돌려놓는다
//        stale-links-test kept                      링크로 남는 일(이름 바꾸기, chmod, 같은 시각 매기기)과 끊기는 일(쓰기)
//        stale-links-test same <같은 초|다른 ctime|전 판의 칸>   남은 칸의 번호를 받은 새 파일이 옛 파일의 링크로 보이지 않는다
//        stale-links-test pair                      훅도 속는 짝을 만들어 둔다: /w/pair/old 와 new (백업의 시험이 쓴다)
//   맞으면 "ok" 와 0, 틀리면 까닭과 1
#define _GNU_SOURCE
#include <fcntl.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/time.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#define TABLE "/var/lib/ddnatv/hardlinks"
#define SLOTS 8192u
typedef struct {
    uint64_t dev, ino;
    int64_t mtime_sec, mtime_nsec;
    uint64_t group_dev, group_ino;
    uint32_t state, nlink, ctime_sec, ctime_nsec;
} slot_t;
typedef struct {
    uint32_t magic, version, seq, used, deleted, pad[11];
    slot_t slots[SLOTS];
} table_t;
_Static_assert(sizeof(slot_t) == 64 && offsetof(table_t, slots) == 64, "상류의 표와 같은 꼴");

#define CHECK(ok, ...) do { if (!(ok)) { printf(__VA_ARGS__); printf(" (%d줄)\n", __LINE__); exit(1); } } while (0)

static void nap(int ms) { nanosleep(&(struct timespec){ms / 1000, ms % 1000 * 1000000L}, NULL); }

static void put(const char *path, const char *text) {
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    CHECK(fd >= 0 && write(fd, text, strlen(text)) == (ssize_t)strlen(text), "%s 를 쓰지 못함", path);
    close(fd);
}

static struct stat look(const char *path) {
    struct stat st, sx;
    CHECK(stat(path, &st) == 0, "stat %s", path);
    // statx 로 물어도 같은 답이어야 한다 (coreutils 의 stat 과 ls)
    struct statx x;
    CHECK(statx(AT_FDCWD, path, 0, STATX_NLINK | STATX_INO, &x) == 0, "statx %s", path);
    sx.st_ino = x.stx_ino;
    CHECK(sx.st_ino == st.st_ino && x.stx_nlink == st.st_nlink, "%s: stat 은 링크 %d, statx 는 %d", path, (int)st.st_nlink, (int)x.stx_nlink);
    return st;
}

static int linked(const char *a, const char *b) {
    struct stat x = look(a), y = look(b);
    return x.st_ino == y.st_ino && x.st_dev == y.st_dev;
}

static table_t *table(void) {
    int fd = open(TABLE, O_RDWR);
    CHECK(fd >= 0, "표가 없음");
    void *m = mmap(NULL, sizeof(table_t), PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    CHECK(m != MAP_FAILED, "mmap");
    close(fd);
    return m;
}

// 상류의 hl_hash
static uint32_t hash(uint64_t dev, uint64_t ino) {
    uint64_t h = ino * 0x9E3779B97F4A7C15ull ^ (dev + 0x632BE59BD9B4E019ull) * 0xC2B2AE3D27D4EB4Full;
    return (uint32_t)(h >> 40) & (SLOTS - 1);
}

static slot_t *find(table_t *t, const struct stat *st) {
    for (uint32_t i = hash(st->st_dev, st->st_ino), n = 0; n < SLOTS; n++, i = (i + 1) & (SLOTS - 1))
        if (t->slots[i].state == 0) return NULL;
        else if (t->slots[i].state == 1 && t->slots[i].ino == st->st_ino && t->slots[i].dev == st->st_dev) return &t->slots[i];
    return NULL;
}

// st 의 번호로 적힌 칸을 만든다: 전에 그 번호를 쓰던 파일이 like 의 묶음에 있었는데 훅 밖에서 지워진 꼴
static slot_t *forge(table_t *t, const struct stat *st, const slot_t *like) {
    uint32_t i = hash(st->st_dev, st->st_ino);
    while (t->slots[i].state == 1) i = (i + 1) & (SLOTS - 1);
    slot_t *s = &t->slots[i];
    *s = *like;
    s->dev = st->st_dev;
    s->ino = st->st_ino;
    t->used++;
    return s;
}

static int storm(int procs, int times) {
    int bad = 0, status;
    for (int p = 0; p < procs; p++) {
        if (fork() != 0) continue;
        char own[40], copy[40];
        struct stat st;
        int wrong = 0;
        snprintf(own, sizeof(own), "/w/own%d", p);
        snprintf(copy, sizeof(copy), "/w/link%d", p);
        put(own, "x");
        for (int i = 0; i < times; i++) {
            // 하나가 틀려도 끝까지 한다: 지우기를 건너뛰면 그 뒤로 계속 틀린다
            int bad_link = link(own, copy) != 0 || stat(own, &st) != 0 || st.st_nlink != 2;
            int bad_unlink = unlink(copy) != 0 || stat(own, &st) != 0 || st.st_nlink != 1;
            wrong += bad_link || bad_unlink;
        }
        if (wrong) printf("프로세스 %d: %d번에 %d번 틀림\n", p, times, wrong);
        fflush(stdout);
        _exit(wrong != 0);
    }
    while (wait(&status) > 0) bad |= status;
    CHECK(!bad, "링크의 수가 틀림");
    table_t *t = table();
    CHECK(t->used == 0, "지웠는데 남은 칸 %u", t->used);
    return 0;
}

static void writing(void) {
    int go[2], c;
    CHECK(pipe(go) == 0, "pipe");
    if (fork() == 0) {
        int fd = open(TABLE, O_RDWR);
        struct flock fl = {.l_type = F_WRLCK, .l_whence = SEEK_SET};
        table_t *t = table();
        if (fcntl(fd, F_SETLKW, &fl) != 0) _exit(1);
        t->seq++;
        if (write(go[1], "x", 1) != 1) _exit(1);
        nap(300);
        t->seq++;
        close(fd);
        _exit(0);
    }
    CHECK(read(go[0], &c, 1) == 1, "쓰는 쪽이 시작하지 못함");
    CHECK(look("/w/a").st_nlink == 2, "쓰는 동안 링크가 없다고 답함");
    int status = 1;
    CHECK(wait(&status) > 0 && status == 0, "쓰는 쪽이 실패");
}

int main(int argc, char **argv) {
    const char *how = argc > 1 ? argv[1] : "";
    setvbuf(stdout, NULL, _IOLBF, 0);
    if (!strcmp(how, "storm") && argc == 4) {
        int r = storm(atoi(argv[2]), atoi(argv[3]));
        if (!r) puts("ok");
        return r;
    }
    unlink("/w/a"); unlink("/w/b"); unlink("/w/c"); unlink("/w/d");
    put("/w/a", "old content\n");
    CHECK(link("/w/a", "/w/b") == 0, "link");
    CHECK(linked("/w/a", "/w/b") && look("/w/a").st_nlink == 2, "만든 링크가 링크로 보이지 않음");
    struct stat a = look("/w/a");   // 원본의 번호는 진짜 번호와 같다
    table_t *t = table();
    slot_t *group = find(t, &a);
    CHECK(group, "원본의 칸이 없음");

    if (!strcmp(how, "writing")) {
        writing();
        CHECK(linked("/w/a", "/w/b"), "쓰기가 끝난 뒤");
    } else if (!strcmp(how, "died")) {
        t->seq |= 1;
        CHECK(look("/w/a").st_nlink == 2, "홀수로 남은 표에서 링크가 없다고 답함");
        CHECK(!(t->seq & 1), "seq 가 홀수로 남음");
        t->seq |= 1;
        CHECK(unlink("/w/b") == 0 && look("/w/a").st_nlink == 1 && t->used == 0, "홀수로 남은 표에서 지우니 칸 %u 이 남음", t->used);
    } else if (!strcmp(how, "kept")) {
        CHECK(rename("/w/b", "/w/c") == 0 && linked("/w/a", "/w/c"), "이름을 바꾸니 링크가 끊김");
        nap(20);   // 커널의 시각이 한 칸 넘어가 ctime 이 달라지게
        CHECK(rename("/w/a", "/w/d") == 0 && rename("/w/d", "/w/a") == 0 && linked("/w/a", "/w/c"), "원본의 이름을 바꾸니 링크가 끊김");
        nap(20);
        CHECK(chmod("/w/c", 0600) == 0 && linked("/w/a", "/w/c"), "chmod 하니 링크가 끊김");
        nap(20);
        int fd = open("/w/c", O_RDONLY);
        CHECK(fchmod(fd, 0644) == 0 && linked("/w/a", "/w/c"), "fchmod 하니 링크가 끊김");
        close(fd);
        nap(20);
        struct timespec same[2] = {a.st_atim, a.st_mtim};
        CHECK(utimensat(AT_FDCWD, "/w/c", same, 0) == 0 && linked("/w/a", "/w/c"), "같은 시각을 매기니 링크가 끊김");
        // dpkg 는 링크를 푼 뒤 원본의 시각을 utimes 로 초까지만 매긴다
        struct timeval whole[2] = {{1700000000, 0}, {1700000000, 0}};
        CHECK(unlink("/w/c") == 0 && utimes("/w/a", whole) == 0 && link("/w/a", "/w/c") == 0, "link");
        nap(20);
        CHECK(utimes("/w/c", whole) == 0 && linked("/w/a", "/w/c"), "utimes 로 같은 시각을 매기니 링크가 끊김");
        CHECK(rename("/w/a", "/w/a") == 0 && linked("/w/a", "/w/c"), "제 이름으로 바꾸니 링크가 끊김");
        nap(20);
        fd = open("/w/c", O_WRONLY | O_APPEND);
        CHECK(write(fd, "more\n", 5) == 5, "write");
        close(fd);
        CHECK(!linked("/w/a", "/w/c"), "사본에 쓴 뒤에도 링크로 보임");
        CHECK(rename("/w/c", "/w/b") == 0 && t->used == 0, "쓴 사본의 칸이 이름을 바꿔도 치워지지 않음: %u", t->used);
        CHECK(look("/w/a").st_nlink == 1, "혼자 남은 원본의 링크의 수");
        // 링크를 덮으면 그 칸은 없어진다
        CHECK(link("/w/a", "/w/d") == 0, "link");
        put("/w/c", "NEW CONTENT\n");
        CHECK(rename("/w/c", "/w/d") == 0 && look("/w/a").st_nlink == 1 && !linked("/w/a", "/w/d") && t->used == 0, "덮은 링크의 칸이 남음: %u", t->used);
    } else if ((!strcmp(how, "same") && argc == 3) || !strcmp(how, "pair")) {
        int pair = !strcmp(how, "pair");
        const char *kind = pair ? "" : argv[2];
        // 패키지가 푼 파일처럼 두 파일의 mtime 이 같은 초다. pair 는 나노초까지 같다
        int whole = !strcmp(kind, "전 판의 칸");
        struct timespec when[2] = {{1700000000, whole ? 0 : 5}, {1700000000, whole ? 0 : 5}}, near[2] = {{1700000000, 7}, {1700000000, 7}};
        put("/w/c", "NEW CONTENT\n");
        CHECK(utimensat(AT_FDCWD, "/w/c", !strcmp(kind, "같은 초") ? near : when, 0) == 0, "utimensat");
        struct stat c = look("/w/c");
        slot_t like = *group;
        like.mtime_sec = when[1].tv_sec;
        like.mtime_nsec = when[1].tv_nsec;
        if (!strcmp(kind, "다른 ctime")) {
            like.ctime_sec = (uint32_t)c.st_ctim.tv_sec - 1;
            like.ctime_nsec = (uint32_t)c.st_ctim.tv_nsec | 0x80000000u;
        } else like.ctime_sec = like.ctime_nsec = 0;   // 전 판의 훅이 적은 칸
        forge(t, &c, &like);
        if (pair) {
            CHECK(linked("/w/a", "/w/c"), "나노초까지 같은 전 판의 칸은 링크로 본다");
            mkdir("/w/pair", 0755);
            // 원본의 칸과 꾸민 칸이 같은 묶음이다. 훅은 이름을 바꾼 뒤에도 그렇게 본다
            CHECK(rename("/w/a", "/w/pair/old") == 0 && rename("/w/c", "/w/pair/new") == 0 && linked("/w/pair/old", "/w/pair/new"), "짝이 끊김");
        } else {
            CHECK(!linked("/w/a", "/w/c"), "상관없는 새 파일이 옛 파일의 링크로 보임");
            CHECK(look("/w/c").st_nlink == 1, "새 파일의 링크의 수 %d", (int)look("/w/c").st_nlink);
            CHECK(linked("/w/a", "/w/b"), "맞는 링크까지 끊김");
            uint32_t used = t->used;
            CHECK(rename("/w/c", "/w/d") == 0 && t->used == used - 1, "틀린 칸이 이름을 바꿀 때 치워지지 않음");
        }
    } else {
        fprintf(stderr, "모르는 일: %s\n", how);
        return 2;
    }
    puts("ok");
    return 0;
}
