// Pocketop: 상류에 없는 Pocketop 의 고침 (이전 저장소 #420). 게스트 프로그램(Chrome 등)이 폰 카메라를 웹캠으로 보게 하는 가짜 V4L2 캡처 장치.
// 목록: docs/UPSTREAM.md U-11 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-420-camera.patch 가 부르는 줄을 단다. 상류 vdec.c(가짜 V4L2 디코더)와 같은 방식.
//
// 게스트 프로그램이 /dev/video0 을 열면 커널 장치 대신 memfd 를 주고, 그 fd 의 V4L2 ioctl·poll 을 여기서 답한다. 프레임 버퍼는 그 memfd
// 안에 있어서 프로그램의 mmap(fd, m.offset) 은 가로채지 않아도 커널이 그대로 이어 준다.
//   - 보이는 장치는 이것 하나다 (#420 T2): /dev 를 읽으면 진짜 video* 는 빼고 video0 을 끼워 넣고, /dev/video0 밖의 /dev/video*·/dev/v4l·
//     /sys/class/video4linux 는 없는 것으로 답한다. Linux Chrome 은 /dev 를 opendir·readdir 로 훑어 "video*" 를 열고, /sys 에 이름이
//     없으면 VIDIOC_QUERYCAP 의 card("Pocketop Camera")를 쓴다.
//   - 형식: I420 하나, 크기 하나(앱이 open 때 알려 준 것: cameraOrientation 의 1280x720·720x1280, #420 T9), 30fps.
//   - 앱(io.github.gjaku1031.pocketop.camera.CameraFeed)과 장치를 한 번 열 때마다 연결 하나 (#420 T6): 파일 소켓 /run/pocketop/camera.sock (앱 files/.wayland-rt).
//       open      → "open <프로그램 이름>\n"  ← "size <가로> <세로>\n"     (앱에 닿지 못하면 open 이 ENODEV)
//       STREAMON  → "on\n"                    ← "ok"|"busy"|"denied"\n   (busy = 다른 장치가 찍는 중 → EBUSY (T8), denied = 권한 없음 → EACCES)
//                   ok 뒤로 프레임마다 머리(struct dcam_head) + I420. 카메라가 막히면 앱이 검은 프레임을 이어 보낸다.
//       STREAMOFF → "off\n"                   ← 크기 0 인 머리 (스트림 끝)
//       close     → 연결을 닫는다 (앱이 카메라를 끈다)
//     카메라는 STREAMON 에서만 켠다 (T4): open·질의는 여기서 혼자 답한다.
//   - 연결이 끊기면(Pocketop 이 다시 뜸 등) DQBUF 가 EIO 를 낸다 (T13). poll 은 그때 POLLIN|POLLERR 로 깨워 DQBUF 까지 오게 한다.
//   - 색: Camera2 의 YUV 는 full range(JFIF, BT.601)다. 장치도 그렇게 알리고(colorspace JPEG, quantization FULL) 앱의 검은 프레임은 Y=0.
//   - 시험용 환경 변수 (tools/hook-build/test/camera-test.sh 가 쓴다): DDNATV_CAMERA_SOCKET = 소켓의 게스트 경로,
//     DDNATV_CAMERA_DEV·DDNATV_CAMERA_SYS = /dev·/sys/class/video4linux 대신 볼 게스트 폴더 (CI 기계에는 진짜 V4L2 장치가 없어 가짜 폴더로 가리기를 시험한다).

#if defined(__aarch64__) || defined(DDNATV_CAMERA_ANY_ARCH)
#include <linux/videodev2.h>
#include <poll.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>

#define DCAM_PATH "/dev/video0"
#define DCAM_ENTRY "video0"
#define DCAM_SOCKET "/run/pocketop/camera.sock"
#define DCAM_CARD "Pocketop Camera"
// 한 프로세스가 동시에 여는 장치 수: Chrome 은 장치 훑기와 찍기에 따로 연다
#define DCAM_MAX 8
#define DCAM_BUFS 8
#define DCAM_FPS 30
#define DCAM_DIRS 8
// 앱의 답·프레임을 기다리는 한도. 앱은 카메라가 막혀도 검은 프레임을 이어 보내니, 이만큼 아무것도 없으면 앱이 멈춘 것이다
#define DCAM_WAIT_S 5
#define DCAM_MAGIC 0x4d414344u // "DCAM"

struct dcam_head {
    uint32_t magic, width, height, size; // size 0 = 스트림 끝
};

enum { DCAM_IDLE, DCAM_QUEUED, DCAM_FILLING, DCAM_DONE };
enum { DCAM_DIR_DEV = 1, DCAM_DIR_SYS = 2 };

struct dcam {
    // starting: STREAMON 의 앱 왕복 중 (자물쇠 밖에서 한다). 그동안 이 장치의 다른 ioctl·close 는 끝나기를 기다린다
    int used, fd, efd, sock, nonblock, streaming, broken, thread_on, starting;
    uint32_t w, h, size, bufsize, nbufs, sequence;
    uint8_t *map;
    size_t maplen;
    int state[DCAM_BUFS];
    struct timeval ts[DCAM_BUFS];
    uint32_t seq[DCAM_BUFS];
    uint32_t fifo[DCAM_BUFS], fifo_head, fifo_count;
    pthread_t thread;
};

static struct dcam g_dcam[DCAM_MAX];
static int g_dcam_count;
static pthread_mutex_t g_dcam_lock = PTHREAD_MUTEX_INITIALIZER;
static DIR *g_dcam_dirs[DCAM_DIRS];
static int g_dcam_dir_kind[DCAM_DIRS], g_dcam_dir_given[DCAM_DIRS];
static int g_dcam_ndirs;

static void dcam_log(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static void dcam_log(const char *fmt, ...) {
    char line[256];
    int n = snprintf(line, sizeof(line), "pocketop-camera[%d]: ", (int)getpid());
    va_list ap;
    va_start(ap, fmt);
    if (n > 0 && n < (int)sizeof(line)) n += vsnprintf(line + n, sizeof(line) - n, fmt, ap);
    va_end(ap);
    if (n >= (int)sizeof(line) - 1) n = (int)sizeof(line) - 2;
    if (n > 0) {
        line[n++] = '\n';
        syscall(SYS_write, 2, line, n);
    }
}

static int (*dcam_real_poll(void))(struct pollfd *, nfds_t, int) {
    static int (*real)(struct pollfd *, nfds_t, int);
    if (!real) real = (int (*)(struct pollfd *, nfds_t, int))dlsym(RTLD_NEXT, "poll");
    return real;
}

// 이 파일이 쓰는 fd 는 훅의 close 래퍼를 거치지 않는다 (거기서 다시 이 파일의 자물쇠를 잡는다)
static void dcam_close_fd(int fd) {
    if (fd >= 0) syscall(SYS_close, fd);
}

static int dcam_send_all(int sock, const void *data, size_t len) {
    const char *p = data;
    while (len > 0) {
        long n = syscall(SYS_sendto, sock, p, len, MSG_NOSIGNAL, NULL, 0);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        p += n;
        len -= (size_t)n;
    }
    return 1;
}

static int dcam_recv_all(int sock, void *data, size_t len) {
    char *p = data;
    while (len > 0) {
        long n = syscall(SYS_recvfrom, sock, p, len, 0, NULL, NULL);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return 0;
        p += n;
        len -= (size_t)n;
    }
    return 1;
}

// 답 한 줄 (줄 끝 뺌). 뒤따르는 프레임을 먹지 않게 한 바이트씩 읽는다 (답은 짧다)
static int dcam_recv_line(int sock, char *line, size_t cap) {
    size_t got = 0;
    while (got < cap - 1) {
        char ch;
        if (!dcam_recv_all(sock, &ch, 1)) return 0;
        if (ch == '\n') break;
        line[got++] = ch;
    }
    line[got] = '\0';
    return 1;
}

// 앱의 소켓에 붙어 "open <이름>" 을 보내고 크기를 받는다. 못 하면 -1
static int dcam_connect(uint32_t *w, uint32_t *h) {
    const char *path = getenv("DDNATV_CAMERA_SOCKET");
    if (!path || !*path) path = DCAM_SOCKET;
    int s = (int)syscall(SYS_socket, AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (s < 0) return -1;
    struct sockaddr_un a;
    memset(&a, 0, sizeof(a));
    a.sun_family = AF_UNIX;
    ddnatv_copy_cstr(a.sun_path, sizeof(a.sun_path), path);
    struct timeval tv = { .tv_sec = DCAM_WAIT_S, .tv_usec = 0 };
    syscall(SYS_setsockopt, s, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    syscall(SYS_setsockopt, s, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    // 훅의 connect 래퍼를 거친다: 게스트 경로 /run/pocketop/… 를 앱 폴더의 진짜 자리로 바꾼다
    if (connect(s, (struct sockaddr *)&a, sizeof(a)) < 0) {
        dcam_close_fd(s);
        return -1;
    }
    // 프로그램 이름: 앱이 머리줄 '카메라 사용 중 · <이름>' 에 쓴다. 줄 하나라 빈칸·줄바꿈은 _ 로
    char name[64];
    ddnatv_copy_cstr(name, sizeof(name), program_invocation_short_name ? program_invocation_short_name : "?");
    for (char *p = name; *p; p++)
        if ((unsigned char)*p <= ' ') *p = '_';
    char req[96], line[64];
    snprintf(req, sizeof(req), "open %s\n", name);
    unsigned a1, b1;
    if (!dcam_send_all(s, req, strlen(req)) || !dcam_recv_line(s, line, sizeof(line)) ||
        sscanf(line, "size %u %u", &a1, &b1) != 2 || a1 < 16 || b1 < 16 || a1 > 4096 || b1 > 4096 || (a1 & 1) || (b1 & 1)) {
        dcam_close_fd(s);
        return -1;
    }
    *w = a1;
    *h = b1;
    return s;
}

static struct dcam *dcam_find(int fd) {
    if (fd < 0) return NULL;
    for (int i = 0; i < DCAM_MAX; i++)
        if (g_dcam[i].used && g_dcam[i].fd == fd) return &g_dcam[i];
    return NULL;
}

static void dcam_after_fork(void) {
    // 자식에는 프레임 스레드가 없다: 물려받은 fd 는 그냥 memfd·소켓으로 남긴다
    pthread_mutex_init(&g_dcam_lock, NULL);
    memset(g_dcam, 0, sizeof(g_dcam));
    __atomic_store_n(&g_dcam_count, 0, __ATOMIC_RELEASE);
    memset(g_dcam_dirs, 0, sizeof(g_dcam_dirs));
    __atomic_store_n(&g_dcam_ndirs, 0, __ATOMIC_RELEASE);
}

static void dcam_register_fork(void) {
    pthread_atfork(NULL, NULL, dcam_after_fork);
}

static int dcam_prefix(const char *path, const char *prefix) {
    size_t n = strlen(prefix);
    return strncmp(path, prefix, n) == 0 && (path[n] == '\0' || path[n] == '/');
}

// 장치 폴더·sys 폴더·가짜 장치 경로 (게스트 경로). 보통 /dev, /sys/class/video4linux, /dev/video0. 시험은 환경 변수로 바꾼다
static char g_dcam_dev[128] = "/dev", g_dcam_sys[128] = "/sys/class/video4linux", g_dcam_path[160] = DCAM_PATH;

static void dcam_paths_init(void) {
    const char *d = getenv("DDNATV_CAMERA_DEV"), *y = getenv("DDNATV_CAMERA_SYS");
    if (d && d[0] == '/' && strlen(d) < sizeof(g_dcam_dev)) {
        ddnatv_copy_cstr(g_dcam_dev, sizeof(g_dcam_dev), d);
        snprintf(g_dcam_path, sizeof(g_dcam_path), "%s/%s", g_dcam_dev, DCAM_ENTRY);
    }
    if (y && y[0] == '/' && strlen(y) < sizeof(g_dcam_sys)) ddnatv_copy_cstr(g_dcam_sys, sizeof(g_dcam_sys), y);
}

static void dcam_paths(void) {
    static pthread_once_t once = PTHREAD_ONCE_INIT;
    pthread_once(&once, dcam_paths_init);
}

// 가릴 진짜 V4L2 자리 (#420 T2): 장치 폴더의 video*(가짜 장치 밖)·v4l, sys 폴더 전부
static int dcam_hidden(const char *path) {
    dcam_paths();
    size_t n = strlen(g_dcam_dev);
    if (strncmp(path, g_dcam_dev, n) == 0 && path[n] == '/') {
        const char *rest = path + n + 1;
        if (strncmp(rest, "video", 5) == 0 && strcmp(path, g_dcam_path) != 0) return 1;
        if (strncmp(rest, "v4l", 3) == 0 && (rest[3] == '\0' || rest[3] == '/')) return 1;
    }
    return dcam_prefix(path, g_dcam_sys);
}

// 훅의 fopen 래퍼가 부른다: 가린 자리면 1 (errno ENOENT). Chromium 은 /sys/class/video4linux/…/name 을 ReadFileToString(fopen)으로 읽는다
static int ddnatv_camera_hidden(const char *path) {
    if (!path || path[0] != '/' || !dcam_hidden(path)) return 0;
    errno = ENOENT;
    return 1;
}

// open·openat 이 먼저 부른다. 가짜 장치·가린 자리가 아니면 -2, 아니면 fd 또는 -1(errno)
static int ddnatv_camera_open(const char *path, int flags) {
    if (!path || path[0] != '/') return -2;
    dcam_paths();
    if (strcmp(path, g_dcam_path) != 0) {
        if (!dcam_hidden(path)) return -2;
        errno = ENOENT;
        return -1;
    }
    static pthread_once_t once = PTHREAD_ONCE_INIT;
    pthread_once(&once, dcam_register_fork);
    uint32_t w, h;
    int sock = dcam_connect(&w, &h);
    if (sock < 0) {
        dcam_log("앱(%s)에 닿지 못함: 장치를 열지 않는다", getenv("DDNATV_CAMERA_SOCKET") ? getenv("DDNATV_CAMERA_SOCKET") : DCAM_SOCKET);
        errno = ENODEV;
        return -1;
    }
    int fd = (int)syscall(SYS_memfd_create, "pocketop-camera", (flags & O_CLOEXEC) ? MFD_CLOEXEC : 0);
    int efd = (int)syscall(SYS_eventfd2, 0, EFD_CLOEXEC | EFD_NONBLOCK | EFD_SEMAPHORE);
    if (fd < 0 || efd < 0) {
        int e = errno;
        dcam_close_fd(fd);
        dcam_close_fd(efd);
        dcam_close_fd(sock);
        errno = e;
        return -1;
    }
    pthread_mutex_lock(&g_dcam_lock);
    struct dcam *c = NULL;
    for (int i = 0; i < DCAM_MAX && !c; i++)
        if (!g_dcam[i].used) c = &g_dcam[i];
    if (!c) {
        pthread_mutex_unlock(&g_dcam_lock);
        dcam_close_fd(fd);
        dcam_close_fd(efd);
        dcam_close_fd(sock);
        errno = EBUSY;
        return -1;
    }
    memset(c, 0, sizeof(*c));
    c->used = 1;
    c->fd = fd;
    c->efd = efd;
    c->sock = sock;
    c->nonblock = (flags & O_NONBLOCK) != 0;
    c->w = w;
    c->h = h;
    c->size = w * h * 3 / 2;
    // 버퍼 하나를 쪽(16 KB 쪽 커널 포함)에 맞춘다: 프로그램이 m.offset 으로 mmap 한다
    c->bufsize = (c->size + 0xffffu) & ~0xffffu;
    __atomic_add_fetch(&g_dcam_count, 1, __ATOMIC_RELEASE);
    pthread_mutex_unlock(&g_dcam_lock);
    return fd;
}

// 다 찬 버퍼를 DQBUF 차례에 넣는다 (자물쇠 안에서)
static void dcam_finish(struct dcam *c, int idx) {
    if (c->state[idx] != DCAM_FILLING) return;
    c->state[idx] = DCAM_DONE;
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    c->ts[idx].tv_sec = now.tv_sec;
    c->ts[idx].tv_usec = now.tv_nsec / 1000;
    c->seq[idx] = c->sequence++;
    c->fifo[(c->fifo_head + c->fifo_count) % DCAM_BUFS] = (uint32_t)idx;
    c->fifo_count++;
    uint64_t one = 1;
    syscall(SYS_write, c->efd, &one, sizeof(one));
}

// 프로그램이 넣어 둔(QBUF) 버퍼 하나를 채우는 중으로. 없으면 -1 (자물쇠 안에서)
static int dcam_take_queued(struct dcam *c) {
    for (uint32_t i = 0; i < c->nbufs; i++) {
        if (c->state[i] == DCAM_QUEUED) {
            c->state[i] = DCAM_FILLING;
            return (int)i;
        }
    }
    return -1;
}

// 프레임 스레드: STREAMON 의 "ok" 뒤로 앱이 보내는 프레임을 넣어 둔 버퍼에 받는다. 스트림 끝 머리(크기 0)나 연결 끊김에서 끝난다
static void *dcam_run(void *arg) {
    struct dcam *c = arg;
    uint8_t *scratch = NULL;
    uint32_t frames = 0;
    int ended = 0;
    for (;;) {
        struct dcam_head head;
        if (!dcam_recv_all(c->sock, &head, sizeof(head)) || head.magic != DCAM_MAGIC) break;
        if (head.size == 0) {
            ended = 1;
            break;
        }
        if (head.width != c->w || head.height != c->h || head.size != c->size) break;
        pthread_mutex_lock(&g_dcam_lock);
        int idx = dcam_take_queued(c);
        pthread_mutex_unlock(&g_dcam_lock);
        // 넣어 둔 버퍼가 없으면(프로그램이 늦음) 이 프레임은 버린다
        if (idx < 0 && !scratch) scratch = malloc(c->size);
        uint8_t *dst = idx >= 0 ? c->map + (size_t)idx * c->bufsize : scratch;
        int ok = dst && dcam_recv_all(c->sock, dst, c->size);
        pthread_mutex_lock(&g_dcam_lock);
        if (ok && idx >= 0) dcam_finish(c, idx);
        else if (idx >= 0 && c->state[idx] == DCAM_FILLING) c->state[idx] = DCAM_QUEUED;
        pthread_mutex_unlock(&g_dcam_lock);
        if (!ok) break;
        frames++;
    }
    free(scratch);
    if (!ended) {
        // 앱이 사라졌다(Pocketop 이 다시 뜸 등): 기다리는 쪽을 깨워 DQBUF 가 EIO 를 받게 한다
        dcam_log("앱과의 연결이 끊김 (%u 프레임 뒤): DQBUF 는 EIO", frames);
        pthread_mutex_lock(&g_dcam_lock);
        c->broken = 1;
        uint64_t one = 1;
        syscall(SYS_write, c->efd, &one, sizeof(one));
        pthread_mutex_unlock(&g_dcam_lock);
    } else {
        dcam_log("끔 (%u 프레임)", frames);
    }
    return NULL;
}

static void dcam_drain_events(struct dcam *c) {
    uint64_t v;
    while (syscall(SYS_read, c->efd, &v, sizeof(v)) > 0) {
    }
}

// 버퍼를 모두 프로그램 손으로 (자물쇠 안에서)
static void dcam_reset_buffers(struct dcam *c) {
    for (uint32_t i = 0; i < DCAM_BUFS; i++) c->state[i] = DCAM_IDLE;
    c->fifo_head = c->fifo_count = 0;
    dcam_drain_events(c);
}

// STREAMOFF: 앱에 끄기를 보내고 스트림 끝까지 받는다. 자물쇠 밖에서 부른다: 스레드가 자물쇠를 잡는다
static void dcam_stream_off(struct dcam *c, int closing) {
    pthread_mutex_lock(&g_dcam_lock);
    int had = c->thread_on;
    pthread_t th = c->thread;
    c->thread_on = 0;
    pthread_mutex_unlock(&g_dcam_lock);
    if (had) {
        // 닫을 때는 연결째 끊는다 (앱이 카메라를 끈다). 아니면 "off" 를 보내고 끝 머리를 기다린다
        if (closing || !dcam_send_all(c->sock, "off\n", 4)) shutdown(c->sock, SHUT_RDWR);
        pthread_join(th, NULL);
    }
    pthread_mutex_lock(&g_dcam_lock);
    c->streaming = 0;
    dcam_reset_buffers(c);
    pthread_mutex_unlock(&g_dcam_lock);
}

// 훅의 close 래퍼가 진짜 close 전에 부른다
static void ddnatv_camera_closed(int fd) {
    if (fd < 0 || __atomic_load_n(&g_dcam_count, __ATOMIC_ACQUIRE) == 0) return;
    pthread_mutex_lock(&g_dcam_lock);
    struct dcam *c = dcam_find(fd);
    // STREAMON 의 앱 왕복 중이면 연결을 끊어 왕복을 끝내고 기다린다 (그 스레드가 아직 c 를 쓴다)
    if (c && c->starting) shutdown(c->sock, SHUT_RDWR);
    while (c && c->starting) {
        pthread_mutex_unlock(&g_dcam_lock);
        usleep(1000);
        pthread_mutex_lock(&g_dcam_lock);
    }
    pthread_mutex_unlock(&g_dcam_lock);
    if (!c) return;
    dcam_stream_off(c, 1);
    pthread_mutex_lock(&g_dcam_lock);
    if (c->map) munmap(c->map, c->maplen);
    dcam_close_fd(c->efd);
    dcam_close_fd(c->sock);
    memset(c, 0, sizeof(*c));
    __atomic_sub_fetch(&g_dcam_count, 1, __ATOMIC_RELEASE);
    pthread_mutex_unlock(&g_dcam_lock);
}

// STREAMON: 앱에 켜기를 묻는다. 왕복(앱이 카메라를 켜는 동안, 길면 몇 초)은 자물쇠 밖에서 한다: 다른 장치·다른 스레드의 ioctl·poll 이
// 그동안 서지 않게 (리뷰 지적). 부른 쪽이 자물쇠 안에서 c->starting = 1 로 해 두고, 여기서 끝에 0 으로 한다. 0 또는 -errno
static int dcam_stream_on(struct dcam *c) {
    char line[32];
    int ok = dcam_send_all(c->sock, "on\n", 3) && dcam_recv_line(c->sock, line, sizeof(line));
    pthread_mutex_lock(&g_dcam_lock);
    int r = 0;
    if (!ok) {
        c->broken = 1;
        r = -EIO;
    } else if (strcmp(line, "busy") == 0) {
        r = -EBUSY;
    } else if (strcmp(line, "denied") == 0) {
        r = -EACCES;
    } else if (strcmp(line, "ok") != 0) {
        r = -EIO;
    } else {
        c->streaming = 1;
        c->sequence = 0;
        // 새 스레드는 자물쇠를 잡으려다 여기서 놓을 때까지 기다린다
        if (pthread_create(&c->thread, NULL, dcam_run, c) != 0) {
            // 앱은 이미 보내기 시작했다: 연결째 끊고 이 장치는 망가진 것으로
            shutdown(c->sock, SHUT_RDWR);
            c->streaming = 0;
            c->broken = 1;
            r = -ENOMEM;
        } else {
            c->thread_on = 1;
        }
    }
    c->starting = 0;
    pthread_mutex_unlock(&g_dcam_lock);
    if (r == 0) dcam_log("켬 %ux%u", c->w, c->h);
    return r;
}

static void dcam_fill_pix(struct dcam *c, struct v4l2_pix_format *pix) {
    memset(pix, 0, sizeof(*pix));
    pix->width = c->w;
    pix->height = c->h;
    pix->pixelformat = V4L2_PIX_FMT_YUV420;
    pix->field = V4L2_FIELD_NONE;
    pix->bytesperline = c->w;
    pix->sizeimage = c->size;
    // Camera2 YUV 는 full range BT.601 (JFIF): 받는 쪽이 16..235 로 늘려 보지 않게
    pix->colorspace = V4L2_COLORSPACE_JPEG;
    pix->ycbcr_enc = V4L2_YCBCR_ENC_601;
    pix->quantization = V4L2_QUANTIZATION_FULL_RANGE;
    pix->xfer_func = V4L2_XFER_FUNC_SRGB;
}

static void dcam_fill_buffer(struct dcam *c, uint32_t idx, struct v4l2_buffer *b) {
    uint32_t type = b->type;
    memset(b, 0, sizeof(*b));
    b->index = idx;
    b->type = type;
    b->memory = V4L2_MEMORY_MMAP;
    b->m.offset = idx * c->bufsize;
    b->length = c->bufsize;
    b->field = V4L2_FIELD_NONE;
    b->flags = V4L2_BUF_FLAG_MAPPED | V4L2_BUF_FLAG_TIMESTAMP_MONOTONIC | V4L2_BUF_FLAG_TSTAMP_SRC_EOF;
    if (c->state[idx] == DCAM_QUEUED || c->state[idx] == DCAM_FILLING) b->flags |= V4L2_BUF_FLAG_QUEUED;
    if (c->state[idx] == DCAM_DONE) b->flags |= V4L2_BUF_FLAG_DONE;
}

static int dcam_reqbufs(struct dcam *c, struct v4l2_requestbuffers *r) {
    if (r->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || r->memory != V4L2_MEMORY_MMAP) return -EINVAL;
    if (c->streaming) return -EBUSY;
#ifdef V4L2_BUF_CAP_SUPPORTS_MMAP
    r->capabilities = V4L2_BUF_CAP_SUPPORTS_MMAP;
#endif
    dcam_reset_buffers(c);
    if (r->count == 0) {
        // memfd 는 줄이지 않는다: 프로그램이 아직 매핑을 들고 있으면 줄인 자리에서 SIGBUS 가 난다
        c->nbufs = 0;
        return 0;
    }
    uint32_t n = r->count < 2 ? 2 : r->count > DCAM_BUFS ? DCAM_BUFS : r->count;
    size_t len = (size_t)n * c->bufsize;
    if (len > c->maplen) {
        if (syscall(SYS_ftruncate, c->fd, (long)len) < 0) return -ENOMEM;
        void *m = mmap(NULL, len, PROT_READ | PROT_WRITE, MAP_SHARED, c->fd, 0);
        if (m == MAP_FAILED) return -ENOMEM;
        if (c->map) munmap(c->map, c->maplen);
        c->map = m;
        c->maplen = len;
    }
    c->nbufs = n;
    r->count = n;
    return 0;
}

// *off = 1 이면 부른 쪽이 자물쇠 밖에서 STREAMOFF 를, *on = 1 이면 STREAMON 의 앱 왕복을 마저 한다
static int dcam_ioctl_locked(struct dcam *c, unsigned long req, void *arg, int *off, int *on) {
    switch (req) {
    case VIDIOC_QUERYCAP: {
        struct v4l2_capability *cap = arg;
        memset(cap, 0, sizeof(*cap));
        snprintf((char *)cap->driver, sizeof(cap->driver), "pocketop");
        snprintf((char *)cap->card, sizeof(cap->card), DCAM_CARD);
        snprintf((char *)cap->bus_info, sizeof(cap->bus_info), "platform:pocketop-camera");
        cap->version = (6u << 16) | (1u << 8);
        cap->device_caps = V4L2_CAP_VIDEO_CAPTURE | V4L2_CAP_STREAMING;
        cap->capabilities = cap->device_caps | V4L2_CAP_DEVICE_CAPS;
        return 0;
    }
    case VIDIOC_ENUM_FMT: {
        struct v4l2_fmtdesc *f = arg;
        if (f->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || f->index != 0) return -EINVAL;
        uint32_t type = f->type;
        memset(f, 0, sizeof(*f));
        f->type = type;
        f->pixelformat = V4L2_PIX_FMT_YUV420;
        snprintf((char *)f->description, sizeof(f->description), "Planar YUV 4:2:0");
        return 0;
    }
    case VIDIOC_ENUM_FRAMESIZES: {
        struct v4l2_frmsizeenum *s = arg;
        if (s->index != 0 || s->pixel_format != V4L2_PIX_FMT_YUV420) return -EINVAL;
        s->type = V4L2_FRMSIZE_TYPE_DISCRETE;
        s->discrete.width = c->w;
        s->discrete.height = c->h;
        return 0;
    }
    case VIDIOC_ENUM_FRAMEINTERVALS: {
        struct v4l2_frmivalenum *i = arg;
        if (i->index != 0 || i->pixel_format != V4L2_PIX_FMT_YUV420 || i->width != c->w || i->height != c->h) return -EINVAL;
        i->type = V4L2_FRMIVAL_TYPE_DISCRETE;
        i->discrete.numerator = 1;
        i->discrete.denominator = DCAM_FPS;
        return 0;
    }
    case VIDIOC_G_FMT:
    case VIDIOC_S_FMT:
    case VIDIOC_TRY_FMT: {
        struct v4l2_format *f = arg;
        if (f->type != V4L2_BUF_TYPE_VIDEO_CAPTURE) return -EINVAL;
        // 크기·형식은 하나뿐이다: 무엇을 달라 해도 그것으로 고쳐 답한다 (V4L2 규약)
        dcam_fill_pix(c, &f->fmt.pix);
        return 0;
    }
    case VIDIOC_G_PARM:
    case VIDIOC_S_PARM: {
        struct v4l2_streamparm *p = arg;
        if (p->type != V4L2_BUF_TYPE_VIDEO_CAPTURE) return -EINVAL;
        memset(&p->parm.capture, 0, sizeof(p->parm.capture));
        p->parm.capture.capability = V4L2_CAP_TIMEPERFRAME;
        p->parm.capture.timeperframe.numerator = 1;
        p->parm.capture.timeperframe.denominator = DCAM_FPS;
        p->parm.capture.readbuffers = DCAM_BUFS;
        return 0;
    }
    case VIDIOC_ENUMINPUT: {
        struct v4l2_input *in = arg;
        if (in->index != 0) return -EINVAL;
        memset(in, 0, sizeof(*in));
        snprintf((char *)in->name, sizeof(in->name), "Camera");
        in->type = V4L2_INPUT_TYPE_CAMERA;
        return 0;
    }
    case VIDIOC_G_INPUT:
        *(int *)arg = 0;
        return 0;
    case VIDIOC_S_INPUT:
        return *(int *)arg == 0 ? 0 : -EINVAL;
    case VIDIOC_REQBUFS:
        return dcam_reqbufs(c, arg);
    case VIDIOC_QUERYBUF: {
        struct v4l2_buffer *b = arg;
        if (b->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || b->index >= c->nbufs) return -EINVAL;
        dcam_fill_buffer(c, b->index, b);
        return 0;
    }
    case VIDIOC_QBUF: {
        struct v4l2_buffer *b = arg;
        if (b->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || b->memory != V4L2_MEMORY_MMAP || b->index >= c->nbufs) return -EINVAL;
        if (c->state[b->index] != DCAM_IDLE) return -EINVAL;
        c->state[b->index] = DCAM_QUEUED;
        dcam_fill_buffer(c, b->index, b);
        return 0;
    }
    case VIDIOC_DQBUF: {
        struct v4l2_buffer *b = arg;
        if (b->type != V4L2_BUF_TYPE_VIDEO_CAPTURE || b->memory != V4L2_MEMORY_MMAP) return -EINVAL;
        if (!c->streaming) return -EINVAL;
        if (c->fifo_count == 0) return c->broken ? -EIO : -EAGAIN; // 막는 fd 면 부른 쪽이 기다렸다 다시 (dcam_ioctl)
        uint32_t idx = c->fifo[c->fifo_head];
        c->fifo_head = (c->fifo_head + 1) % DCAM_BUFS;
        c->fifo_count--;
        uint64_t v;
        syscall(SYS_read, c->efd, &v, sizeof(v));
        c->state[idx] = DCAM_IDLE;
        dcam_fill_buffer(c, idx, b);
        b->bytesused = c->size;
        b->timestamp = c->ts[idx];
        b->sequence = c->seq[idx];
        return 0;
    }
    case VIDIOC_STREAMON:
        if (*(int *)arg != V4L2_BUF_TYPE_VIDEO_CAPTURE || c->nbufs == 0) return -EINVAL;
        if (c->streaming) return 0;
        if (c->broken) return -EIO;
        c->starting = 1;
        *on = 1;
        return 0;
    case VIDIOC_STREAMOFF:
        if (*(int *)arg != V4L2_BUF_TYPE_VIDEO_CAPTURE) return -EINVAL;
        *off = 1;
        return 0;
    default:
        // 조절값(QUERYCTRL 등)·이벤트는 없다: V4L2 규약의 "지원하지 않음"
        return _IOC_TYPE(req) == 'V' ? -EINVAL : -ENOTTY;
    }
}

// 가짜 장치의 ioctl 이면 1 을 돌려주고 *rc 에 답
static int dcam_ioctl(int fd, unsigned long req, void *arg, int *rc) {
    if (__atomic_load_n(&g_dcam_count, __ATOMIC_ACQUIRE) == 0) return 0;
    pthread_mutex_lock(&g_dcam_lock);
    struct dcam *c = dcam_find(fd);
    if (!c) {
        pthread_mutex_unlock(&g_dcam_lock);
        return 0;
    }
    if (!arg) {
        pthread_mutex_unlock(&g_dcam_lock);
        errno = EFAULT;
        *rc = -1;
        return 1;
    }
    for (;;) {
        // 다른 스레드가 이 장치의 STREAMON 왕복 중이면 끝나기를 기다린다 (그동안 장치 상태가 반쯤이다)
        while (c->starting) {
            pthread_mutex_unlock(&g_dcam_lock);
            usleep(1000);
            pthread_mutex_lock(&g_dcam_lock);
            if (dcam_find(fd) != c) {
                pthread_mutex_unlock(&g_dcam_lock);
                errno = EBADF;
                *rc = -1;
                return 1;
            }
        }
        int off = 0, on = 0;
        int r = dcam_ioctl_locked(c, req, arg, &off, &on);
        if (on) {
            pthread_mutex_unlock(&g_dcam_lock);
            r = dcam_stream_on(c);
            if (r < 0) {
                errno = -r;
                *rc = -1;
            } else {
                *rc = 0;
            }
            return 1;
        }
        if (off) {
            pthread_mutex_unlock(&g_dcam_lock);
            dcam_stream_off(c, 0);
            *rc = 0;
            return 1;
        }
        // 막는 fd 의 DQBUF: 프레임(또는 끊김)이 올 때까지 기다린다
        if (r == -EAGAIN && req == VIDIOC_DQBUF && !c->nonblock) {
            int efd = c->efd;
            pthread_mutex_unlock(&g_dcam_lock);
            struct pollfd p = { .fd = efd, .events = POLLIN };
            dcam_real_poll()(&p, 1, 1000);
            pthread_mutex_lock(&g_dcam_lock);
            if (dcam_find(fd) != c) {
                pthread_mutex_unlock(&g_dcam_lock);
                errno = EBADF;
                *rc = -1;
                return 1;
            }
            continue;
        }
        pthread_mutex_unlock(&g_dcam_lock);
        if (r < 0) {
            errno = -r;
            *rc = -1;
        } else {
            *rc = 0;
        }
        return 1;
    }
}

int ioctl(int fd, unsigned long req, ...) {
    static int (*real)(int, unsigned long, ...);
    va_list ap;
    va_start(ap, req);
    void *arg = va_arg(ap, void *);
    va_end(ap);
    int rc;
    // 요청 번호는 아래 32비트만 본다 (커널도 unsigned int 로 자른다). Chromium 은 번호를 int 로 넘겨(V4L2CaptureDevice::ioctl(int, int, void*))
    // VIDIOC_QUERYCAP(0x80685600) 같은 위 비트가 선 값이 0xffffffff80685600 로 부호 확장돼 온다: 그대로 견주면 ENOTTY 라
    // Chrome 이 장치를 열고도 목록에서 뺐다 (#420 실기 12-06)
    if (dcam_ioctl(fd, (unsigned int)req, arg, &rc)) return rc;
    if (!real) real = (int (*)(int, unsigned long, ...))dlsym(RTLD_NEXT, "ioctl");
    rc = real(fd, req, arg);
#ifndef DDNATV_HOST_TEST
    // 앱에게 막힌 SIOCGIFHWADDR 는 장치의 종류만 답한다 (ifaddrs.c, F-174)
    if (rc < 0 && errno == EACCES && (unsigned int)req == SIOCGIFHWADDR) rc = pif_hwaddr(fd, arg);
#endif
    return rc;
}

// 가짜 장치의 poll 은 그 장치의 eventfd(다 찬 버퍼 수, 끊기면 1 더)로 바꿔 기다린다
int poll(struct pollfd *fds, nfds_t n, int timeout) {
    int (*real)(struct pollfd *, nfds_t, int) = dcam_real_poll();
    if (__atomic_load_n(&g_dcam_count, __ATOMIC_ACQUIRE) == 0 || !fds || n == 0) return real(fds, n, timeout);
    struct pollfd local[16], *p = NULL;
    int ours = 0, idle = 0;
    pthread_mutex_lock(&g_dcam_lock);
    for (nfds_t i = 0; i < n; i++) {
        struct dcam *c = dcam_find(fds[i].fd);
        if (!c) continue;
        if (!p) {
            p = n <= 16 ? local : malloc(n * sizeof(*p));
            if (!p) break;
            memcpy(p, fds, n * sizeof(*p));
        }
        ours = 1;
        // 스트림이 돌지 않는 장치는 V4L2 처럼 바로 POLLERR
        if (c->streaming) p[i].fd = c->efd, p[i].events = POLLIN;
        else p[i].fd = -1, idle = 1;
    }
    pthread_mutex_unlock(&g_dcam_lock);
    if (!ours) {
        if (p && p != local) free(p);
        return real(fds, n, timeout);
    }
    int r = real(p, n, idle ? 0 : timeout);
    if (r >= 0) {
        r = 0;
        pthread_mutex_lock(&g_dcam_lock);
        for (nfds_t i = 0; i < n; i++) {
            if (p[i].fd != fds[i].fd) {
                struct dcam *c = dcam_find(fds[i].fd);
                short ev = 0;
                if (p[i].fd < 0) ev = POLLERR;
                else if (p[i].revents & POLLIN) ev = (short)(fds[i].events & (POLLIN | POLLRDNORM));
                // 끊긴 장치: DQBUF 까지 와서 EIO 를 받게 POLLIN 도 같이 (POLLERR 만이면 Chrome 이 poll 만 되풀이한다)
                if (c && c->broken) ev |= POLLERR | (short)(fds[i].events & POLLIN);
                fds[i].revents = ev;
            } else {
                fds[i].revents = p[i].revents;
            }
            if (fds[i].revents) r++;
        }
        pthread_mutex_unlock(&g_dcam_lock);
    }
    if (p != local) free(p);
    return r;
}

int __poll_chk(struct pollfd *fds, nfds_t n, int timeout, size_t fdslen) {
    (void)fdslen;
    return poll(fds, n, timeout);
}

// 장치 폴더(끝의 / 는 몇 개든)면 DCAM_DIR_DEV, sys 폴더면 DCAM_DIR_SYS
static int dcam_dir_kind_of(const char *name) {
    if (!name) return 0;
    dcam_paths();
    size_t n = strlen(g_dcam_dev), m = strlen(g_dcam_sys);
    if (strncmp(name, g_dcam_dev, n) == 0 && strspn(name + n, "/") == strlen(name + n)) return DCAM_DIR_DEV;
    if (strncmp(name, g_dcam_sys, m) == 0 && strspn(name + m, "/") == strlen(name + m)) return DCAM_DIR_SYS;
    return 0;
}

// /dev 를 읽지 못하면(SELinux 가 앱에 막는 기기) rootfs 의 /dev 를 대신 읽게 한다: 거기에 video0 을 끼워 넣어 장치는 보인다.
// 시험은 읽을 수 없는 장치 폴더(DDNATV_CAMERA_DEV)로 이 길을 탄다
static DIR *ddnatv_camera_dir_fallback(const char *name, DIR *(*open_dir)(const char *)) {
    if (dcam_dir_kind_of(name) != DCAM_DIR_DEV || (errno != EACCES && errno != EPERM) || !g_ddnatv_root[0]) return NULL;
    char path[PATH_MAX];
    snprintf(path, sizeof(path), "%s/dev", g_ddnatv_root);
    return open_dir(path);
}

// /dev·/sys/class/video4linux 를 읽는 DIR 을 기억한다: 진짜 V4L2 항목은 빼고, /dev 에는 끝에 video0 을 끼워 넣는다
static void ddnatv_camera_dir_opened(const char *name, DIR *d) {
    int kind = dcam_dir_kind_of(name);
    if (!d || !kind) return;
    pthread_mutex_lock(&g_dcam_lock);
    for (int i = 0; i < DCAM_DIRS; i++) {
        if (!g_dcam_dirs[i]) {
            g_dcam_dirs[i] = d;
            g_dcam_dir_kind[i] = kind;
            g_dcam_dir_given[i] = 0;
            __atomic_add_fetch(&g_dcam_ndirs, 1, __ATOMIC_RELEASE);
            break;
        }
    }
    pthread_mutex_unlock(&g_dcam_lock);
}

// 기억한 DIR 이면 그 종류, 아니면 0. at_end 면 video0 을 끼워 넣을 차례인지(*give). forget 이면 잊는다
static int dcam_dir_lookup(DIR *d, int at_end, int forget, int *give) {
    if (give) *give = 0;
    if (__atomic_load_n(&g_dcam_ndirs, __ATOMIC_ACQUIRE) == 0) return 0;
    int kind = 0;
    pthread_mutex_lock(&g_dcam_lock);
    for (int i = 0; i < DCAM_DIRS; i++) {
        if (g_dcam_dirs[i] != d) continue;
        kind = g_dcam_dir_kind[i];
        if (forget) {
            g_dcam_dirs[i] = NULL;
            __atomic_sub_fetch(&g_dcam_ndirs, 1, __ATOMIC_RELEASE);
        } else if (at_end && kind == DCAM_DIR_DEV && !g_dcam_dir_given[i]) {
            g_dcam_dir_given[i] = 1;
            *give = 1;
        }
        break;
    }
    pthread_mutex_unlock(&g_dcam_lock);
    return kind;
}

// 가릴 항목인지: /dev 의 video*·v4l, /sys/class/video4linux 의 . .. 밖 모두
static int dcam_hide_entry(int kind, const char *name) {
    if (kind == DCAM_DIR_DEV) return strncmp(name, "video", 5) == 0 || strcmp(name, "v4l") == 0;
    return strcmp(name, ".") != 0 && strcmp(name, "..") != 0;
}

#define DCAM_READDIR(fn, type)                                                                \
    struct type *fn(DIR *d) {                                                                 \
        static struct type *(*real)(DIR *);                                                   \
        static __thread struct type fake;                                                     \
        if (!real) real = (struct type * (*)(DIR *)) dlsym(RTLD_NEXT, #fn);                   \
        for (;;) {                                                                            \
            struct type *e = real(d);                                                         \
            int give, kind = dcam_dir_lookup(d, e == NULL, 0, &give);                         \
            if (e && kind && dcam_hide_entry(kind, e->d_name)) continue;                      \
            if (e || !give) return e;                                                         \
            memset(&fake, 0, sizeof(fake));                                                   \
            fake.d_ino = 1;                                                                   \
            fake.d_reclen = sizeof(fake);                                                     \
            fake.d_type = DT_CHR;                                                             \
            snprintf(fake.d_name, sizeof(fake.d_name), DCAM_ENTRY);                           \
            return &fake;                                                                     \
        }                                                                                     \
    }
DCAM_READDIR(readdir, dirent)
DCAM_READDIR(readdir64, dirent64)

int closedir(DIR *d) {
    static int (*real)(DIR *);
    if (!real) real = (int (*)(DIR *))dlsym(RTLD_NEXT, "closedir");
    dcam_dir_lookup(d, 0, 1, NULL);
    return real(d);
}

// ---- stat 계열 (#420): 폰의 진짜 /dev/video0 은 앱에 막혀(EACCES) 있다. Chromium 은 /dev/video* 를 FileEnumerator 로 훑으며
// 항목마다 stat 을 하고 실패한 것을 버려(base/files/file_enumerator_posix.cc), 장치 목록에 웹캠이 안 보였다 (ffmpeg 은 stat 없이 열어 됐다).
// 가짜 장치는 문자 장치(major 81 = V4L2, 0666, 지금 사용자)로 답하고, 가린 V4L2 자리는 없음(ENOENT)으로 답한다.
static void dcam_fill_stat(struct stat *st) {
    memset(st, 0, sizeof(*st));
    st->st_dev = makedev(0, 5); // devtmpfs 처럼
    st->st_ino = 0xdca0;
    st->st_mode = S_IFCHR | 0666;
    st->st_nlink = 1;
    st->st_uid = getuid();
    st->st_gid = getgid();
    st->st_rdev = makedev(81, 0);
    st->st_blksize = 4096;
    st->st_atime = st->st_mtime = st->st_ctime = time(NULL);
}

// 경로 stat: 0 = 가짜 장치로 채움, -1 = 가린 자리(errno ENOENT), -2 = 우리 경로가 아님 (원래 stat 으로)
static int ddnatv_camera_stat(const char *path, struct stat *st) {
    if (!path || path[0] != '/') return -2;
    dcam_paths();
    if (strcmp(path, g_dcam_path) == 0) {
        if (!st) {
            errno = EFAULT;
            return -1;
        }
        dcam_fill_stat(st);
        return 0;
    }
    if (dcam_hidden(path)) {
        errno = ENOENT;
        return -1;
    }
    return -2;
}

// 가짜 장치 fd 의 fstat (fd 는 memfd 라 그대로면 보통 파일로 보인다): 0 = 채움, -2 = 우리 fd 아님
// 카메라를 열지 않은 프로그램에서는 잠그지 않는다. 모든 우분투 프로그램의 fstat 이 여기를 지나고, fork 에서 잠금을 푸는
// dcam_register_fork 는 카메라를 열 때 등록된다: 여기서 잠그면 그 순간 다른 스레드가 fork 한 자식의 첫 fstat 이 영영 멈춘다
static int ddnatv_camera_fstat(int fd, struct stat *st) {
    if (fd < 0 || !st || __atomic_load_n(&g_dcam_count, __ATOMIC_ACQUIRE) == 0) return -2;
    pthread_mutex_lock(&g_dcam_lock);
    struct dcam *c = dcam_find(fd);
    pthread_mutex_unlock(&g_dcam_lock);
    if (!c) return -2;
    dcam_fill_stat(st);
    return 0;
}

// fstatat·__fxstatat 의 (dirfd, 경로, flags): 절대 경로이거나 AT_EMPTY_PATH 로 가짜 fd 를 물을 때만. 결과는 ddnatv_camera_stat 과 같다
static int ddnatv_camera_statat(int dirfd, const char *path, struct stat *st, int flags) {
    if (path && path[0] == '\0' && (flags & AT_EMPTY_PATH)) return ddnatv_camera_fstat(dirfd, st);
    return ddnatv_camera_stat(path, st);
}

static int ddnatv_camera_statx(int dirfd, const char *path, int flags, struct statx *sx) {
    struct stat st;
    int r = ddnatv_camera_statat(dirfd, path, &st, flags);
    if (r != 0) return r;
    if (!sx) {
        errno = EFAULT;
        return -1;
    }
    memset(sx, 0, sizeof(*sx));
    sx->stx_mask = STATX_BASIC_STATS;
    sx->stx_blksize = (unsigned)st.st_blksize;
    sx->stx_nlink = 1;
    sx->stx_uid = st.st_uid;
    sx->stx_gid = st.st_gid;
    sx->stx_mode = (unsigned short)st.st_mode;
    sx->stx_ino = st.st_ino;
    sx->stx_atime.tv_sec = sx->stx_mtime.tv_sec = sx->stx_ctime.tv_sec = st.st_mtime;
    sx->stx_rdev_major = 81;
    sx->stx_rdev_minor = 0;
    sx->stx_dev_major = 0;
    sx->stx_dev_minor = 5;
    return 0;
}

// realpath: 가짜 장치는 그 경로 그대로 (원래 realpath 는 막힌 진짜 /dev/video0 을 lstat 하다 EACCES). 우리 경로가 아니면 NULL·errno 0
static char *ddnatv_camera_realpath(const char *path, char *resolved) {
    if (!path || path[0] != '/') return NULL;
    dcam_paths();
    if (strcmp(path, g_dcam_path) != 0) return NULL;
    if (resolved) {
        ddnatv_copy_cstr(resolved, PATH_MAX, g_dcam_path);
        return resolved;
    }
    return strdup(g_dcam_path);
}

#else
static int ddnatv_camera_stat(const char *path, struct stat *st) {
    (void)path;
    (void)st;
    return -2;
}
static int ddnatv_camera_fstat(int fd, struct stat *st) {
    (void)fd;
    (void)st;
    return -2;
}
static int ddnatv_camera_statat(int dirfd, const char *path, struct stat *st, int flags) {
    (void)dirfd;
    (void)path;
    (void)st;
    (void)flags;
    return -2;
}
static int ddnatv_camera_statx(int dirfd, const char *path, int flags, struct statx *sx) {
    (void)dirfd;
    (void)path;
    (void)flags;
    (void)sx;
    return -2;
}
static char *ddnatv_camera_realpath(const char *path, char *resolved) {
    (void)path;
    (void)resolved;
    return NULL;
}
static int ddnatv_camera_hidden(const char *path) {
    (void)path;
    return 0;
}
static int ddnatv_camera_open(const char *path, int flags) {
    (void)path;
    (void)flags;
    return -2;
}
static void ddnatv_camera_closed(int fd) { (void)fd; }
static void ddnatv_camera_dir_opened(const char *name, DIR *d) {
    (void)name;
    (void)d;
}
static DIR *ddnatv_camera_dir_fallback(const char *name, DIR *(*open_dir)(const char *)) {
    (void)name;
    (void)open_dir;
    return NULL;
}
#endif

// 훅의 stat 계열 래퍼 첫머리에 단다 (patches/pocketop-420-camera.patch): 가짜 장치·가린 자리면 여기서 답하고 돌아간다
#define DDNATV_CAMERA_STAT(p, st)                                              \
    do {                                                                       \
        int dcam_r_ = ddnatv_camera_stat((p), (struct stat *)(void *)(st));    \
        if (dcam_r_ != -2) return dcam_r_;                                     \
    } while (0)
#define DDNATV_CAMERA_STATAT(fd, p, st, fl)                                            \
    do {                                                                               \
        int dcam_r_ = ddnatv_camera_statat((fd), (p), (struct stat *)(void *)(st), (fl)); \
        if (dcam_r_ != -2) return dcam_r_;                                             \
    } while (0)
#define DDNATV_CAMERA_FSTAT(fd, st)                                            \
    do {                                                                       \
        int dcam_r_ = ddnatv_camera_fstat((fd), (struct stat *)(void *)(st));  \
        if (dcam_r_ != -2) return dcam_r_;                                     \
    } while (0)
