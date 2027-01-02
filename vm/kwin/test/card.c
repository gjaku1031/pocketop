// 렌더 노드를 열면 카드 노드를 연다: 소프트웨어 GL 은 그림의 버퍼를 카드 노드에서만 만든다. KWin 은 vgem 이 아니면 렌더 노드를 고른다
#define _GNU_SOURCE
#include <dlfcn.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>

static const char *swap(const char *path)
{
    const char *node = getenv("NODE"), *card = getenv("CARD");
    return path && node && card && !strcmp(path, node) ? card : path;
}

#define OPEN(name)                                                \
    int name(const char *path, int flags, ...)                    \
    {                                                             \
        static int (*real)(const char *, int, ...);               \
        va_list rest;                                             \
        va_start(rest, flags);                                    \
        int mode = flags & (O_CREAT | O_TMPFILE) ? va_arg(rest, int) : 0; \
        va_end(rest);                                             \
        if (!real)                                                \
            real = dlsym(RTLD_NEXT, #name);                       \
        return real(swap(path), flags, mode);                     \
    }

OPEN(open)
OPEN(open64)
