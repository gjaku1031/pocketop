/* Pocketop 게스트 GPU 보조 라이브러리 (LD_PRELOAD, pocketop-chrome·pocketop-desktop 이 붙인다).
 *  - drm.c (DroidDeck, GPL-3.0): KGSL fd 에 대한 drmPrime*Handle 흉내 (GEM 핸들이 없는 KGSL 에서 dmabuf 왕복)
 *  - drmGetVersion: KGSL 을 가짜 /dev/dri/renderD128 로 쓸 때 DRM_IOCTL_VERSION 이 실패해서
 *    Chrome 이 렌더 노드를 버리고 GPU 버퍼 대신 CPU 복사로 화면을 넘기던 것을 막는다.
 *  - crash.c: 터미널(ghostty)이 죽은 자리를 로그에. GPU 의 일은 아니지만 데스크탑의 프로그램에 이미 끼우는 것이 이것이다 (#150) */
#include "drm.c"
#include "crash.c"
#include <stdio.h>
#include <string.h>
#include <errno.h>
#include <unistd.h>
#include <stdint.h>
#include <stdlib.h>

typedef struct pocketop_drm_version {
  int version_major, version_minor, version_patchlevel;
  int name_len; char *name;
  int date_len; char *date;
  int desc_len; char *desc;
} pocketop_drm_version;

pocketop_drm_version *drmGetVersion(int fd) {
  if (is_kgsl(fd)) {
    pocketop_drm_version *v = calloc(1, sizeof(*v));
    if (!v) return NULL;
    v->version_major = 1;
    v->name = strdup("kgsl"); v->name_len = 4;
    v->date = strdup("20261127"); v->date_len = 8;
    v->desc = strdup("Adreno KGSL (Pocketop)"); v->desc_len = (int)strlen(v->desc);
    return v;
  }
  pocketop_drm_version *(*fn)(int) = (pocketop_drm_version *(*)(int))dlsym(RTLD_NEXT, "drmGetVersion");
  return fn ? fn(fd) : NULL;
}

/* 가짜 렌더 노드라 libdrm 은 종류를 모른다고 답하고, 그러면 libva 가 영상 해독 드라이버(ADR-0085)를 열지 않는다.
 * 영상 해독을 켠 데스크탑(TERMUX_VA_BRIDGE)에서 libva 가 물을 때만 렌더 노드라고 답한다. 나머지는 늘 진짜 libdrm 의 답이다:
 * Xwayland 와 Mesa 의 EGL 도 이것을 물어 화면 그리는 길을 가르므로, 그쪽의 답은 켜도 바꾸지 않는다. */
static int asked_by_libva(void *caller) {
  Dl_info lib;
  if (!getenv("TERMUX_VA_BRIDGE") || !dladdr(caller, &lib) || !lib.dli_fname) return 0;
  const char *name = strrchr(lib.dli_fname, '/');
  return strncmp(name ? name + 1 : lib.dli_fname, "libva", 5) == 0;
}

int drmGetNodeTypeFromFd(int fd) {
  if (asked_by_libva(__builtin_return_address(0)) && is_kgsl(fd)) return 2; /* DRM_NODE_RENDER */
  int (*fn)(int) = (int (*)(int))dlsym(RTLD_NEXT, "drmGetNodeTypeFromFd");
  if (!fn) { /* 부른 쪽이 dlopen 으로만 올라와 libdrm 이 전역에 없다 */
    void *drm = dlopen("libdrm.so.2", RTLD_LAZY | RTLD_NOLOAD);
    if (drm) fn = (int (*)(int))dlsym(drm, "drmGetNodeTypeFromFd");
  }
  if (fn) return fn(fd);
  errno = ENOSYS;
  return -1;
}

/* Chrome 은 libdrm 을 자기 안에 정적으로 넣어서 drmGetVersion 을 가로챌 수 없다: 그 아래의
 * ioctl(DRM_IOCTL_VERSION) 을 KGSL fd 에 한해 직접 답한다 (커널 규약: 버퍼에 len 만큼 복사, len 은 실제 길이). */
#include <stdarg.h>
#define POCKETOP_DRM_IOCTL_VERSION _IOWR('d', 0x00, struct dd_drm_version)

static void pocketop_put(const char *s, size_t *len, char *buf) {
  size_t n = strlen(s);
  if (buf && *len) memcpy(buf, s, *len < n ? *len : n);
  *len = n;
}

int ioctl(int fd, unsigned long req, ...) {
  va_list ap;
  va_start(ap, req);
  void *arg = va_arg(ap, void *);
  va_end(ap);
  /* GEM_CLOSE: drm.c 가 흉내 낸 핸들을 놓는다 (이게 없으면 가져온 dmabuf 가 영영 안 풀려 GPU 메모리가 샌다
   * — KWin 이 "zink: couldn't allocate memory" 뒤 GL_OUT_OF_MEMORY 로 죽던 원인) */
  int rc;
  if (dd_drm_gem_close(fd, req, arg, &rc)) return rc;
  if (req == POCKETOP_DRM_IOCTL_VERSION && arg && is_kgsl(fd)) {
    struct dd_drm_version *v = arg;
    v->major = 1; v->minor = 0; v->patch = 0;
    pocketop_put("kgsl", &v->name_len, v->name);
    pocketop_put("20261127", &v->date_len, v->date);
    pocketop_put("Adreno KGSL (Pocketop)", &v->desc_len, v->desc);
    return 0;
  }
  static int (*real_ioctl)(int, unsigned long, ...);
  if (!real_ioctl) real_ioctl = (int (*)(int, unsigned long, ...))dlsym(RTLD_NEXT, "ioctl");
  rc = real_ioctl(fd, req, arg);
  /* 진단: POCKETOP_IOCTL_LOG 가 있으면 실패한 KGSL/dma-heap ioctl 을 errno 와 함께 남긴다 */
  if (rc < 0) {
    static int want = -1;
    if (want < 0) want = getenv("POCKETOP_IOCTL_LOG") != NULL;
    unsigned type = (req >> 8) & 0xff, nr = req & 0xff;
    if (want && (type == 0x09 || type == 'H')) {
      int e = errno;
      long long extra = -1;
      if (type == 0x09 && nr == 0x48 && arg) {           /* GPUOBJ_IMPORT: dmabuf 크기 */
        unsigned long long priv = *(unsigned long long *)arg;
        int dfd = priv ? *(int *)(uintptr_t)priv : -1;
        if (dfd >= 0) { off_t cur = lseek(dfd, 0, SEEK_CUR); extra = lseek(dfd, 0, SEEK_END); lseek(dfd, cur < 0 ? 0 : cur, SEEK_SET); }
      } else if (arg) extra = (long long)*(unsigned long long *)arg;
      char path[64] = "", link[128] = "";
      snprintf(path, sizeof path, "/proc/self/fd/%d", fd);
      ssize_t n = readlink(path, link, sizeof link - 1); if (n > 0) link[n] = 0;
      fprintf(stderr, "[pocketopgpu] ioctl fail pid=%d dev=%s type=0x%x nr=0x%x errno=%d (%s) arg0/size=%lld\n",
              getpid(), link, type, nr, e, strerror(e), extra);
      errno = e;
    }
  }
  return rc;
}
