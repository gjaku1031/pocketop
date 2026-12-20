// Pocketop: openat2 의 RESOLVE_BENEATH 를 커널 없이 지킨다. 폴더가 든 압축을 게스트의 tar 가 못 풀던 것(guest-tar, F-11).
// 목록: docs/UPSTREAM.md U-16 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// files.c 의 openat2 바로 앞에 넣고 거기서 부른다 (patches/pocketop-openat2.patch). 시험은 test/openat2-test.sh.
//
// 까닭: 안드로이드는 앱의 openat2 를 막는다(ENOSYS). 우분투의 tar 는 CVE-2025-45582 를 고친 뒤로(1.35+dfsg-4ubuntu0.2) 푸는 폴더를
// openat2(RESOLVE_BENEATH)로 연다: 압축 안의 링크를 거쳐 폴더 밖에 쓰지 못하게 하려는 것이다. tar 가 쓰는 gnulib 에는 커널이 모르면
// 스스로 걷는 코드가 있지만, 우분투 26.04 의 glibc 2.43 에 openat2 가 있어 그 코드가 묶이지 않았다. 그래서 되돌아갈 데가 없다.
//
// 하는 일: 길을 한 칸씩 O_NOFOLLOW 로 연다. 링크를 만나면 그 글을 읽어 남은 길 앞에 붙인다. 절대 경로와 맨 처음 폴더 위로 가는 ".." 은
// 커널처럼 EXDEV 로 거절한다. 커널에게 ".." 을 열게 하지 않고 처음부터 다시 걷는다: 걷는 사이 누가 폴더를 옮겨도 밖으로 나가지 않는다.
// 한 칸은 훅의 openat·readlinkat 으로 연다: 묶은 폴더(/sdcard 같은 것)가 다른 프로그램에서와 같게 보인다.
// 커널과 다른 것: 안에서 더한 O_NOFOLLOW 와 (끝이 / 인 이름의) O_DIRECTORY 가 fcntl(F_GETFL) 에 보인다. 여는 때에만 뜻이 있는 표시다.

#define DOP_BENEATH 0x08ull
#define DOP_NO_MAGICLINKS 0x02ull // 매직 링크의 글은 절대 경로이거나 없는 이름이라 BENEATH 만으로 막힌다
#define DOP_NO_SYMLINKS 0x04ull
#define DOP_LINKS 40 // 커널의 MAXSYMLINKS
#define DOP_DIR (O_PATH | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)

// 걸어서 뜻을 다 지킬 수 있는 플래그. 여기 없는 것(O_TMPFILE, O_ASYNC, 모르는 비트)이 하나라도 있으면 손대지 않는다
#define DOP_FLAGS (O_ACCMODE | O_CREAT | O_EXCL | O_NOCTTY | O_TRUNC | O_APPEND | O_NONBLOCK | O_SYNC | O_DSYNC | O_DIRECT | \
                   O_DIRECTORY | O_NOFOLLOW | O_NOATIME | O_CLOEXEC | O_PATH)
#define DOP_PATH_FLAGS (O_PATH | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC)

// 커널이 EINVAL 로 거절하는 조합도 여기서 걸러 ENOSYS 로 남긴다: 틀린 성공보다 낫다
static int dop_can(const struct ddnatv_open_how *how, size_t usize) {
    uint64_t flags = how->flags, resolve = how->resolve;
    if (usize != sizeof(*how)) return 0;
    if (!(resolve & DOP_BENEATH) || (resolve & ~(DOP_BENEATH | DOP_NO_MAGICLINKS | DOP_NO_SYMLINKS))) return 0;
    if (flags & ~(uint64_t)DOP_FLAGS) return 0;
    if ((flags & O_PATH) && (flags & ~(uint64_t)DOP_PATH_FLAGS)) return 0;
    if ((flags & O_CREAT) && (flags & O_DIRECTORY)) return 0;
    return !(how->mode & ~(flags & O_CREAT ? 07777ull : 0ull));
}

// 지금 폴더를 next 로 바꾼다. next 가 -1 이면 실패이고 errno 는 그대로다
static int dop_step(int *cur, int dirfd, int next) {
    if (next == -1) return -1;
    int saved = errno;
    if (*cur != dirfd) close(*cur);
    errno = saved;
    *cur = next;
    return 0;
}

// 지나온 폴더 이름들(done, "a/b/c")을 처음부터 다시 연다
static int dop_rewalk(int *cur, int dirfd, const char *done) {
    char name[NAME_MAX + 1];
    if (*cur != dirfd) close(*cur);
    *cur = dirfd;
    while (*done) {
        size_t n = strcspn(done, "/");
        memcpy(name, done, n);
        name[n] = '\0';
        done += n + (done[n] == '/');
        if (dop_step(cur, dirfd, openat(*cur, name, DOP_DIR)) != 0) return -1;
    }
    return 0;
}

static int dop_walk(int *cur, int dirfd, char *todo, int flags, mode_t mode, uint64_t resolve) {
    char done[PATH_MAX] = "", name[NAME_MAX + 1], link[PATH_MAX];
    size_t depth = 0; // done 의 길이. 이름은 모두 todo 에서 왔지만 링크가 길을 늘리므로 넘치는지 본다
    int links = 0;
    for (;;) {
        size_t n = strcspn(todo, "/");
        char *rest = todo + n;
        char *next = rest + strspn(rest, "/");
        int last = *next == '\0', slash = *rest == '/';
        if (n > NAME_MAX) {
            errno = ENAMETOOLONG;
            return -1;
        }
        memcpy(name, todo, n);
        name[n] = '\0';
        int up = strcmp(name, "..") == 0, dot = strcmp(name, ".") == 0;
        int make_dir = last && slash && !up && !dot && (flags & O_CREAT); // 커널은 끝이 / 인 이름을 만들지 않는다
        if (up || (dot && !last) || make_dir) { // 이름을 찾지 않아도 지금 폴더에 들어갈 권한이 있어야 한다
            int here = openat(*cur, ".", DOP_DIR);
            if (here < 0) return -1;
            close(here);
        }
        if (make_dir) {
            errno = EISDIR;
            return -1;
        }
        if (up) {
            if (depth == 0) {
                errno = EXDEV;
                return -1;
            }
            while (depth > 0 && done[--depth] != '/') {}
            done[depth] = '\0';
            if (dop_rewalk(cur, dirfd, done) != 0) return -1;
        }
        if (up || dot) {
            if (last) return openat(*cur, ".", flags, mode);
            memmove(todo, next, strlen(next) + 1);
            continue;
        }
        int follow = 1, fd;
        if (last) {
            // 끝에 / 가 붙은 이름은 폴더여야 하고 O_NOFOLLOW 여도 링크를 따라간다 (커널과 같다)
            follow = slash || !(flags & O_NOFOLLOW);
            fd = openat(*cur, name, flags | O_NOFOLLOW | (slash ? O_DIRECTORY : 0), mode);
            struct stat st;
            // O_PATH 는 링크 자체도 연다
            if (fd >= 0 && (!follow || !(flags & O_PATH) || syscall(SYS_fstat, fd, &st) != 0 || !S_ISLNK(st.st_mode))) return fd;
            if (fd >= 0) {
                close(fd);
                errno = ELOOP;
            }
        } else {
            fd = openat(*cur, name, DOP_DIR);
            if (fd >= 0) {
                if (depth + n + 2 > sizeof(done)) {
                    close(fd);
                    errno = ENAMETOOLONG;
                    return -1;
                }
                if (depth > 0) done[depth++] = '/';
                memcpy(done + depth, name, n + 1);
                depth += n;
                dop_step(cur, dirfd, fd);
                memmove(todo, next, strlen(next) + 1);
                continue;
            }
        }
        int failed = errno;
        if (!follow || (failed != ELOOP && failed != ENOTDIR)) return -1;
        ssize_t len = readlinkat(*cur, name, link, sizeof(link));
        if (len < 0) { // 링크가 아니다
            errno = failed;
            return -1;
        }
        size_t tail = strlen(rest);
        if (resolve & DOP_NO_SYMLINKS || ++links > DOP_LINKS) errno = ELOOP;
        else if (len == 0) errno = ENOENT;
        else if (link[0] == '/') errno = EXDEV;
        else if ((size_t)len + tail >= PATH_MAX) errno = ENAMETOOLONG;
        else errno = 0;
        if (errno != 0) return -1;
        memmove(todo + len, rest, tail + 1);
        memcpy(todo, link, (size_t)len);
    }
}

static __thread int t_syscall_redirect; // privileged.c: syscall() 로 부른 것이면 0 이 아니다

// 커널이 openat2 를 모를 때 files.c 의 openat2 가 부른다. 인자는 부른 쪽이 준 그대로다.
// syscall(SYS_openat2) 로 부른 쪽은 커널이 모를 때 갈 길을 스스로 갖고 있어 전처럼 ENOSYS 를 준다
static int dop_openat2(int dirfd, const char *path, const struct ddnatv_open_how *how, size_t usize) {
    if (t_syscall_redirect || !dop_can(how, usize)) {
        errno = ENOSYS;
        return -1;
    }
    char todo[PATH_MAX];
    size_t len = strnlen(path, sizeof(todo));
    if (len == 0 || len == sizeof(todo) || path[0] == '/') {
        errno = len == 0 ? ENOENT : len == sizeof(todo) ? ENAMETOOLONG : EXDEV;
        return -1;
    }
    memcpy(todo, path, len + 1);
    int saved = errno, cur = dirfd;
    int fd = dop_walk(&cur, dirfd, todo, (int)how->flags, (mode_t)how->mode, how->resolve);
    int failed = errno;
    if (cur != dirfd) close(cur);
    errno = fd < 0 ? failed : saved;
    return fd;
}
