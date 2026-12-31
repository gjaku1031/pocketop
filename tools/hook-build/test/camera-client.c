// 가짜 V4L2 카메라(pocketop/camera.c + patches/pocketop-420-camera.patch, #420)의 시험 클라이언트. 게스트 프로그램처럼 훅 아래에서 돈다.
// Linux Chrome 이 웹캠을 쓰는 순서를 그대로 밟는다: /dev 훑기 → QUERYCAP → ENUM_FMT·FRAMESIZES·FRAMEINTERVALS → S_FMT·S_PARM
// → REQBUFS·QUERYBUF·mmap·QBUF → STREAMON → poll·DQBUF·QBUF → STREAMOFF → close.
// usage: camera-client <stream|busy|denied|eio|noapp|hidden|fallback|slowon|setid> <가로> <세로> [프레임 수]
//   stream: 프레임을 받는다 / busy: 두 번째 장치의 STREAMON 이 EBUSY / denied: STREAMON 이 EACCES
//   eio: 앱이 끊으면 DQBUF 가 EIO / noapp: 앱이 없으면 open 이 ENODEV / hidden: 진짜 V4L2 자리가 가려진다 (opendir·open·fopen)
//   fallback: 장치 폴더를 읽지 못하면 rootfs /dev 를 대신 읽고 video0 이 보인다
//   slowon: 한 장치의 STREAMON 이 앱을 기다리는 동안 다른 장치의 ioctl 이 서지 않는다
//   setid: 켠 채로 libc 의 setgid 가 돌아온다 (glibc 는 모든 스레드에 시그널 33 을 보내고 답을 기다린다)
//   모든 모드: video0 은 stat·lstat·fstatat·statx·access·realpath 에 문자 장치(81, 0666)로 보이고, 연 fd 의 fstat 도 그렇다
//   (Chromium 은 /dev 를 훑으며 항목마다 stat 하고 실패한 것을 버린다)
// 장치 폴더·sys 폴더는 훅과 같은 환경 변수 DDNATV_CAMERA_DEV·DDNATV_CAMERA_SYS (없으면 /dev·/sys/class/video4linux)
#define _GNU_SOURCE
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/videodev2.h>
#include <poll.h>
#include <pthread.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>
#include <limits.h>
#include <time.h>
#include <unistd.h>

#define NBUF 4

static unsigned w, h;
static unsigned char *map[NBUF];
static size_t len[NBUF];
static unsigned nbuf, size;
static const char *dev_dir = "/dev", *sys_dir = "/sys/class/video4linux";
static char dev_path[256];

static int fail(const char *what) {
    printf("FAIL %s (errno %d %s)\n", what, errno, strerror(errno));
    return 1;
}

static double now_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1e3 + t.tv_nsec / 1e6;
}

// 가짜 장치의 stat 모양: 문자 장치, major 81, 0666
static int is_cam(const struct stat *st) {
    return S_ISCHR(st->st_mode) && major(st->st_rdev) == 81 && (st->st_mode & 0777) == 0666;
}

// 장치 폴더의 video0 의 stat 계열 (Chromium FileEnumerator 는 stat, 다른 프로그램은 lstat·statx·access·realpath)
static int stat_dev(void) {
    struct stat st;
    if (stat(dev_path, &st) < 0 || !is_cam(&st)) return fail("stat video0 은 문자 장치 81 이어야");
    if (lstat(dev_path, &st) < 0 || !is_cam(&st)) return fail("lstat video0");
    if (fstatat(AT_FDCWD, dev_path, &st, 0) < 0 || !is_cam(&st)) return fail("fstatat video0");
    struct statx sx;
    if (statx(AT_FDCWD, dev_path, 0, STATX_BASIC_STATS, &sx) < 0 || !S_ISCHR(sx.stx_mode) || sx.stx_rdev_major != 81)
        return fail("statx video0");
    if (access(dev_path, R_OK | W_OK) < 0) return fail("access video0 R_OK|W_OK");
    if (access(dev_path, F_OK) < 0) return fail("access video0 F_OK");
    char rp[PATH_MAX];
    if (!realpath(dev_path, rp) || strcmp(rp, dev_path) != 0) return fail("realpath video0");
    char p[300];
    snprintf(p, sizeof(p), "%s/video1", dev_dir);
    if (stat(p, &st) == 0 || errno != ENOENT) return fail("가린 video1 의 stat 은 ENOENT 여야");
    return 0;
}

// 장치 폴더를 읽어 video 로 시작하는 항목: video0 하나여야 한다. keep 이 있으면 그 항목(V4L2 가 아닌 것)은 그대로 보여야 한다.
// Chromium 처럼 video0 을 stat 해 살아남는지도 본다
static int scan_dev(const char *keep) {
    if (stat_dev()) return 1;
    DIR *d = opendir(dev_dir);
    if (!d) return fail("opendir 장치 폴더");
    int ours = 0, other = 0, kept = 0;
    struct dirent *e;
    while ((e = readdir(d)) != NULL) {
        if (strcmp(e->d_name, "video0") == 0) {
            char p[300];
            struct stat st;
            snprintf(p, sizeof(p), "%s/%s", dev_dir, e->d_name);
            if (stat(p, &st) < 0 || !is_cam(&st)) { printf("FAIL 장치 폴더를 훑다 %s 의 stat 이 실패 (Chromium 은 버린다)\n", p); closedir(d); return 1; }
            ours++;
        } else if (strncmp(e->d_name, "video", 5) == 0 || strcmp(e->d_name, "v4l") == 0) other++;
        else if (keep && strcmp(e->d_name, keep) == 0) kept++;
    }
    closedir(d);
    if (ours != 1 || other != 0) { printf("FAIL %s 에 video0 이 %d 번, 다른 V4L2 항목이 %d 개\n", dev_dir, ours, other); return 1; }
    if (keep && kept != 1) { printf("FAIL %s 의 %s 가 보이지 않음 (V4L2 가 아닌 항목은 그대로여야)\n", dev_dir, keep); return 1; }
    return 0;
}

// 그 경로를 열면 ENOENT 여야 한다 (open·fopen·fopen64)
static int gone_path(const char *path) {
    if (open(path, O_RDONLY) >= 0 || errno != ENOENT) { printf("FAIL open %s 는 ENOENT 여야 (errno %d)\n", path, errno); return 1; }
    FILE *f = fopen(path, "r");
    if (f || errno != ENOENT) { printf("FAIL fopen %s 는 ENOENT 여야 (errno %d)\n", path, errno); return 1; }
    f = fopen64(path, "re");
    if (f || errno != ENOENT) { printf("FAIL fopen64 %s 는 ENOENT 여야 (errno %d)\n", path, errno); return 1; }
    return 0;
}

struct slow_arg { int fd; int rc, err; };
static void *slow_streamon(void *arg) {
    struct slow_arg *a = arg;
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    a->rc = ioctl(a->fd, VIDIOC_STREAMON, &type);
    a->err = errno;
    return NULL;
}

// 장치를 열고 Chrome 처럼 질의한 뒤 버퍼를 넣어 둔다 (STREAMON 전까지)
static int prepare(int *out) {
    int fd = open(dev_path, O_RDWR);
    if (fd < 0) return fail("open video0");
    struct stat fst;
    if (fstat(fd, &fst) < 0 || !is_cam(&fst)) return fail("연 장치의 fstat 은 문자 장치 81 이어야");
    struct v4l2_capability cap;
    if (ioctl(fd, VIDIOC_QUERYCAP, &cap) < 0) return fail("QUERYCAP");
    if (strcmp((char *)cap.card, "Pocketop Camera") != 0) { printf("FAIL card '%s'\n", cap.card); return 1; }
    // Chromium 은 요청 번호를 int 로 넘겨 위 비트가 부호 확장돼 온다 (0xffffffff80685600): 그래도 같은 요청이어야 한다 (#420 실기 12-06)
    int chrome_req = (int)VIDIOC_QUERYCAP;
    memset(&cap, 0, sizeof(cap));
    if (ioctl(fd, (unsigned long)(long)chrome_req, &cap) < 0 || strcmp((char *)cap.card, "Pocketop Camera") != 0)
        return fail("부호 확장된 QUERYCAP (Chromium 꼴)");
    unsigned caps = (cap.capabilities & V4L2_CAP_DEVICE_CAPS) ? cap.device_caps : cap.capabilities;
    if (!(caps & V4L2_CAP_VIDEO_CAPTURE) || !(caps & V4L2_CAP_STREAMING) || (caps & V4L2_CAP_VIDEO_OUTPUT)) return fail("caps");
    struct v4l2_fmtdesc fd0 = { .index = 0, .type = V4L2_BUF_TYPE_VIDEO_CAPTURE };
    if (ioctl(fd, VIDIOC_ENUM_FMT, &fd0) < 0 || fd0.pixelformat != V4L2_PIX_FMT_YUV420) return fail("ENUM_FMT 0");
    struct v4l2_fmtdesc fd1 = { .index = 1, .type = V4L2_BUF_TYPE_VIDEO_CAPTURE };
    if (ioctl(fd, VIDIOC_ENUM_FMT, &fd1) == 0 || errno != EINVAL) return fail("ENUM_FMT 1 은 EINVAL 이어야");
    struct v4l2_frmsizeenum fs = { .index = 0, .pixel_format = V4L2_PIX_FMT_YUV420 };
    if (ioctl(fd, VIDIOC_ENUM_FRAMESIZES, &fs) < 0 || fs.type != V4L2_FRMSIZE_TYPE_DISCRETE) return fail("ENUM_FRAMESIZES");
    if (fs.discrete.width != w || fs.discrete.height != h) {
        printf("FAIL 크기 %ux%u (바라는 것 %ux%u)\n", fs.discrete.width, fs.discrete.height, w, h);
        return 1;
    }
    struct v4l2_frmsizeenum fs1 = { .index = 1, .pixel_format = V4L2_PIX_FMT_YUV420 };
    if (ioctl(fd, VIDIOC_ENUM_FRAMESIZES, &fs1) == 0) return fail("크기는 하나만 알려야");
    struct v4l2_frmivalenum fi = { .index = 0, .pixel_format = V4L2_PIX_FMT_YUV420, .width = w, .height = h };
    if (ioctl(fd, VIDIOC_ENUM_FRAMEINTERVALS, &fi) < 0 || fi.discrete.numerator != 1 || fi.discrete.denominator != 30)
        return fail("ENUM_FRAMEINTERVALS");
    struct v4l2_queryctrl qc = { .id = V4L2_CTRL_FLAG_NEXT_CTRL };
    if (ioctl(fd, VIDIOC_QUERYCTRL, &qc) == 0 || errno != EINVAL) return fail("QUERYCTRL 은 EINVAL 이어야");
    int pending;
    if (ioctl(fd, FIONREAD, &pending) == 0 || errno != ENOTTY) return fail("V4L2 가 아닌 ioctl 은 ENOTTY 여야");
    struct v4l2_format f = { .type = V4L2_BUF_TYPE_VIDEO_CAPTURE };
    f.fmt.pix.width = 640;
    f.fmt.pix.height = 480;
    f.fmt.pix.pixelformat = V4L2_PIX_FMT_YUYV;
    if (ioctl(fd, VIDIOC_S_FMT, &f) < 0) return fail("S_FMT");
    if (f.fmt.pix.width != w || f.fmt.pix.height != h || f.fmt.pix.pixelformat != V4L2_PIX_FMT_YUV420) return fail("S_FMT 이 장치 형식으로 고쳐 답해야");
    // Camera2 YUV 는 full range (JFIF): 받는 쪽이 16..235 로 다시 늘리지 않게
    if (f.fmt.pix.colorspace != V4L2_COLORSPACE_JPEG || f.fmt.pix.quantization != V4L2_QUANTIZATION_FULL_RANGE ||
        f.fmt.pix.ycbcr_enc != V4L2_YCBCR_ENC_601)
        return fail("색 범위는 full range BT.601 (colorspace JPEG) 여야");
    size = f.fmt.pix.sizeimage;
    struct v4l2_streamparm sp = { .type = V4L2_BUF_TYPE_VIDEO_CAPTURE };
    if (ioctl(fd, VIDIOC_S_PARM, &sp) < 0 || !(sp.parm.capture.capability & V4L2_CAP_TIMEPERFRAME)) return fail("S_PARM");
    struct v4l2_requestbuffers rb = { .count = NBUF, .type = V4L2_BUF_TYPE_VIDEO_CAPTURE, .memory = V4L2_MEMORY_MMAP };
    if (ioctl(fd, VIDIOC_REQBUFS, &rb) < 0 || rb.count < 2 || rb.count > NBUF) return fail("REQBUFS");
    nbuf = rb.count;
    for (unsigned i = 0; i < nbuf; i++) {
        struct v4l2_buffer b = { .index = i, .type = V4L2_BUF_TYPE_VIDEO_CAPTURE, .memory = V4L2_MEMORY_MMAP };
        if (ioctl(fd, VIDIOC_QUERYBUF, &b) < 0) return fail("QUERYBUF");
        len[i] = b.length;
        map[i] = mmap(NULL, b.length, PROT_READ, MAP_SHARED, fd, b.m.offset);
        if (map[i] == MAP_FAILED) return fail("mmap");
        if (ioctl(fd, VIDIOC_QBUF, &b) < 0) return fail("QBUF");
    }
    struct pollfd idle = { .fd = fd, .events = POLLIN };
    if (poll(&idle, 1, 0) != 1 || !(idle.revents & POLLERR)) return fail("스트림 전 poll 은 POLLERR");
    *out = fd;
    return 0;
}

// 프레임 하나: poll → DQBUF → 확인 → QBUF. DQBUF 의 errno 를 돌려준다 (0 = 받음)
static int one_frame(int fd, unsigned n, unsigned *last_seq) {
    struct pollfd p = { .fd = fd, .events = POLLIN | POLLPRI };
    int r = poll(&p, 1, 3000);
    if (r != 1 || !(p.revents & POLLIN)) { printf("FAIL %u 번째 프레임 poll r=%d revents=%x\n", n, r, p.revents); return -1; }
    struct v4l2_buffer b = { .type = V4L2_BUF_TYPE_VIDEO_CAPTURE, .memory = V4L2_MEMORY_MMAP };
    if (ioctl(fd, VIDIOC_DQBUF, &b) < 0) return errno;
    if (b.bytesused != size || b.index >= nbuf) { printf("FAIL DQBUF 크기·번호\n"); return -1; }
    if (n > 0 && b.sequence <= *last_seq) { printf("FAIL sequence 가 늘지 않음\n"); return -1; }
    *last_seq = b.sequence;
    const unsigned char *y = map[b.index], *u = y + w * h;
    if (y[0] < 17 || y[0] != y[w * h - 1] || u[0] != 128 || u[w * h / 2 - 1] != 128) {
        printf("FAIL %u 번째 프레임의 밝기 %u·%u 색차 %u\n", n, y[0], y[w * h - 1], u[0]);
        return -1;
    }
    if (ioctl(fd, VIDIOC_QBUF, &b) < 0) { printf("FAIL QBUF 다시\n"); return -1; }
    return 0;
}

static int finish(int fd) {
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE;
    if (ioctl(fd, VIDIOC_STREAMOFF, &type) < 0) return fail("STREAMOFF");
    for (unsigned i = 0; i < nbuf; i++) munmap(map[i], len[i]);
    struct v4l2_requestbuffers rb = { .count = 0, .type = V4L2_BUF_TYPE_VIDEO_CAPTURE, .memory = V4L2_MEMORY_MMAP };
    if (ioctl(fd, VIDIOC_REQBUFS, &rb) < 0) return fail("REQBUFS 0");
    return close(fd) < 0 ? fail("close") : 0;
}

static void *idle(void *arg) {
    (void)arg;
    for (;;) pause();
    return NULL;
}

static void too_long(int sig) {
    (void)sig;
    static const char text[] = "FAIL 켠 채로 부른 setgid 가 돌아오지 않음\n";
    if (write(1, text, sizeof(text) - 1) < 0) { /* 끝 코드로 안다 */ }
    _exit(1);
}

// 시그널 sig 를 막은 스레드의 수
static int blocking(int sig) {
    char path[300], line[200];
    int n = 0;
    DIR *d = opendir("/proc/self/task");
    for (struct dirent *e; d && (e = readdir(d)) != NULL;) {
        snprintf(path, sizeof(path), "/proc/self/task/%s/status", e->d_name);
        FILE *f = e->d_name[0] == '.' ? NULL : fopen(path, "r");
        while (f && fgets(line, sizeof(line), f))
            if (strncmp(line, "SigBlk:", 7) == 0) n += (int)(strtoull(line + 7, NULL, 16) >> (sig - 1) & 1);
        if (f) fclose(f);
    }
    if (d) closedir(d);
    return n;
}

int main(int argc, char **argv) {
    if (argc < 4) return fail("usage");
    const char *mode = argv[1];
    w = (unsigned)atoi(argv[2]);
    h = (unsigned)atoi(argv[3]);
    unsigned frames = argc > 4 ? (unsigned)atoi(argv[4]) : 10;
    int type = V4L2_BUF_TYPE_VIDEO_CAPTURE, fd;
    if (getenv("DDNATV_CAMERA_DEV")) dev_dir = getenv("DDNATV_CAMERA_DEV");
    if (getenv("DDNATV_CAMERA_SYS")) sys_dir = getenv("DDNATV_CAMERA_SYS");
    snprintf(dev_path, sizeof(dev_path), "%s/video0", dev_dir);

    if (strcmp(mode, "hidden") == 0) {
        // 시험 폴더에는 video1·v4l(가릴 것)과 keep(그대로 둘 것)이 있다. 진짜 /dev 면 keep 은 보지 않는다
        if (scan_dev(getenv("DDNATV_CAMERA_DEV") ? "keep" : NULL)) return 1;
        DIR *d = opendir(sys_dir);
        int listed = 0;
        if (d) {
            struct dirent *e;
            while ((e = readdir(d)) != NULL)
                if (strcmp(e->d_name, ".") && strcmp(e->d_name, "..")) { printf("FAIL %s 에 %s 가 보임\n", sys_dir, e->d_name); return 1; }
            closedir(d);
            listed = 1;
        }
        char p[300];
        snprintf(p, sizeof(p), "%s/video1", dev_dir);
        if (gone_path(p)) return 1;
        snprintf(p, sizeof(p), "%s/v4l/by-id", dev_dir);
        if (gone_path(p)) return 1;
        snprintf(p, sizeof(p), "%s/video1/name", sys_dir);
        if (gone_path(p)) return 1;
        printf("ok 진짜 V4L2 자리가 가려짐 (%s · %s%s, open·fopen·fopen64)\n", dev_dir, sys_dir, listed ? "" : " 없음");
        return 0;
    }
    if (strcmp(mode, "fallback") == 0) {
        // 장치 폴더를 읽을 수 없다: rootfs /dev 를 대신 읽고 거기 fbmark 와 video0 이 보인다 (video1 은 가린다)
        if (scan_dev("fbmark")) return 1;
        printf("ok 장치 폴더를 읽지 못하면 rootfs /dev 로 (video0 보임)\n");
        return 0;
    }
    if (strcmp(mode, "slowon") == 0) {
        // 첫 장치의 STREAMON 이 앱을 기다리는 동안(앱 흉내 slow=) 둘째 장치를 열고 질의한다: 전역 자물쇠에 서면 그만큼 늦는다
        if (prepare(&fd)) return 1;
        struct slow_arg a = { .fd = fd };
        pthread_t t;
        double t0 = now_ms();
        pthread_create(&t, NULL, slow_streamon, &a);
        usleep(100 * 1000);
        int fd2 = open(dev_path, O_RDWR);
        if (fd2 < 0) return fail("둘째 장치 open");
        struct v4l2_capability cap;
        double q0 = now_ms();
        if (ioctl(fd2, VIDIOC_QUERYCAP, &cap) < 0) return fail("둘째 장치 QUERYCAP");
        double q = now_ms() - q0;
        close(fd2);
        pthread_join(t, NULL);
        double on = now_ms() - t0;
        if (a.rc < 0) { errno = a.err; return fail("느린 STREAMON"); }
        if (q > 200) { printf("FAIL 다른 장치의 QUERYCAP 이 STREAMON 왕복을 기다림 (%.0f ms)\n", q); return 1; }
        unsigned seq = 0;
        if (one_frame(fd, 0, &seq) != 0) return 1;
        if (finish(fd)) return 1;
        printf("ok STREAMON 왕복 %.0f ms 동안 다른 장치의 QUERYCAP %.1f ms\n", on, q);
        return 0;
    }
    if (strcmp(mode, "noapp") == 0) {
        if (open(dev_path, O_RDWR) >= 0 || errno != ENODEV) return fail("앱이 없으면 open 은 ENODEV 여야");
        printf("ok 앱이 없으면 open 이 ENODEV\n");
        return 0;
    }
    if (scan_dev(NULL) || prepare(&fd)) return 1;
    if (strcmp(mode, "denied") == 0) {
        if (ioctl(fd, VIDIOC_STREAMON, &type) == 0 || errno != EACCES) return fail("권한이 없으면 STREAMON 은 EACCES 여야");
        close(fd);
        printf("ok 권한이 없으면 STREAMON 이 EACCES\n");
        return 0;
    }
    if (strcmp(mode, "busy") == 0) {
        int fd2;
        unsigned char *keep[NBUF];
        size_t keep_len[NBUF];
        unsigned keep_n = nbuf;
        memcpy(keep, map, sizeof(map));
        memcpy(keep_len, len, sizeof(len));
        if (ioctl(fd, VIDIOC_STREAMON, &type) < 0) return fail("첫 STREAMON");
        if (prepare(&fd2)) return 1;
        if (ioctl(fd2, VIDIOC_STREAMON, &type) == 0 || errno != EBUSY) return fail("두 번째 STREAMON 은 EBUSY 여야");
        if (finish(fd2)) return 1;
        memcpy(map, keep, sizeof(map));
        memcpy(len, keep_len, sizeof(len));
        nbuf = keep_n;
        unsigned seq = 0;
        if (one_frame(fd, 0, &seq) != 0) return 1;
        if (finish(fd)) return 1;
        printf("ok 두 번째 STREAMON 이 EBUSY, 첫 장치는 그대로 받음\n");
        return 0;
    }
    if (strcmp(mode, "setid") == 0) {
        // glibc 는 프로세스의 첫 스레드를 만들 때 33 을 풀어 준다: 카메라의 스레드가 첫째면 시험이 헛돈다
        pthread_t t;
        if (pthread_create(&t, NULL, idle, NULL) != 0) return fail("pthread_create");
        if (ioctl(fd, VIDIOC_STREAMON, &type) < 0) return fail("STREAMON");
        unsigned seq = 0;
        if (one_frame(fd, 0, &seq) != 0) return 1;
        // 훅의 setgid 는 스스로 답한다: libc 에서 바로 꺼낸 것이라야 다른 스레드를 기다린다
        void *libc = dlopen("libc.so.6", RTLD_NOW | RTLD_NOLOAD);
        int (*set)(gid_t) = libc ? (int (*)(gid_t))dlsym(libc, "setgid") : NULL;
        Dl_info at;
        if (!set || !dladdr((void *)set, &at) || !strstr(at.dli_fname, "libc.so")) return fail("libc 의 setgid 찾기");
        signal(SIGALRM, too_long);
        alarm(10);
        set(getgid()); // 답은 보지 않는다: 훅의 getgid 는 진짜 번호가 아니다
        alarm(0);
        int usr1 = blocking(SIGUSR1);
        if (usr1 != 1) { printf("FAIL SIGUSR1 을 막은 스레드가 %d (바라는 것 1: 프레임 스레드)\n", usr1); return 1; }
        if (finish(fd)) return 1;
        printf("ok 켠 채로 부른 setgid 가 돌아옴, 프레임 스레드는 프로그램의 시그널을 받지 않음\n");
        return 0;
    }
    double t0 = now_ms(), first = 0;
    if (ioctl(fd, VIDIOC_STREAMON, &type) < 0) return fail("STREAMON");
    unsigned seq = 0;
    for (unsigned n = 0; n < frames; n++) {
        int e = one_frame(fd, n, &seq);
        if (strcmp(mode, "eio") == 0 && e == EIO) {
            close(fd);
            printf("ok 앱이 끊은 뒤 DQBUF 가 EIO (%u 프레임 뒤)\n", n);
            return 0;
        }
        if (e != 0) { if (e > 0) { errno = e; return fail("DQBUF"); } return 1; }
        if (n == 0) first = now_ms() - t0;
    }
    if (strcmp(mode, "eio") == 0) { printf("FAIL %u 프레임 동안 EIO 가 없음\n", frames); return 1; }
    double total = now_ms() - t0;
    if (finish(fd)) return 1;
    double fps = frames > 1 ? (frames - 1) * 1000.0 / (total - first) : 0;
    printf("ok %u 프레임, 첫 프레임 %.0f ms, %.1f fps\n", frames, first, fps);
    return 0;
}
