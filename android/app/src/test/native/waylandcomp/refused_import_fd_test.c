/* 컴포지터 vk_present.c 의 close_refused_import_fd 시험. DroidDeck tools/tests/vk_linear_dmabuf_test.c (ac27b583b #4789) 의
 * check_descriptor_identity 를 옮기고, 닫는 함수까지 본다 (GPL-3.0). 들이기를 거절한 드라이버가 dma-buf 의 fd 를 이미 닫았으면
 * 다시 닫지 않는다: 그 번호를 다른 스레드가 새로 받았으면 남의 fd 가 닫힌다. */
#define _GNU_SOURCE
#include <assert.h>
#include <fcntl.h>
#include <stdio.h>
#include <sys/stat.h>
#include <unistd.h>

static int logs;
static void droiddeck_log(const char *tag, const char *fmt, ...) { logs++; }

#include "refused_import_fd.inc"

static int is_open(int fd) { return fcntl(fd, F_GETFD) >= 0; }

int main(void) {
    FILE *buffer = tmpfile(), *other = tmpfile();
    assert(buffer && other);
    const int fd = fileno(buffer);

    /* 드라이버가 닫지 않고 거절: 우리가 닫는다 */
    int owned = dup(fd);
    assert(vkp_fds_name_same_file(owned, fd));
    close_refused_import_fd(owned, fd);
    assert(!is_open(owned) && is_open(fd) && logs == 0);

    /* 드라이버가 닫고 거절: 다시 닫지 않고 한 줄 남긴다 */
    owned = dup(fd);
    close(owned);
    close_refused_import_fd(owned, fd);
    assert(is_open(fd) && logs == 1);

    /* 닫힌 번호를 남이 새로 받았다: 그 fd 는 그대로 있어야 한다 */
    assert(dup2(fileno(other), owned) == owned);
    assert(!vkp_fds_name_same_file(owned, fd));
    close_refused_import_fd(owned, fd);
    assert(is_open(owned) && is_open(fd) && logs == 2);

    close(owned);
    fclose(other);
    fclose(buffer);
    puts("refused_import_fd: ok");
    return 0;
}
