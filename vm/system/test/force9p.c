/* relay 의 문을 거치지 않고 9P 를 붙인다: 폰의 파일이 엉뚱한 때에 붙었을 때 initrd 가 그것을 지우지 않는지 보는 시험의 도구. 제품에는 들지 않는다.
 *   musl-gcc -static -O2 -Wall -Wextra -Werror -o force9p force9p.c
 *   force9p <붙일 자리> [포트, 기본 7105]
 * vsock 포트를 열고 시험(marker9p.py)이 걸어 오기를 기다려, 그 연결을 커널에 넘긴다. 붙으면 0 으로 끝난다. */
#include <linux/vm_sockets.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/mount.h>
#include <sys/socket.h>
#include <unistd.h>

int main(int argc, char **argv) {
    if (argc < 2) return fprintf(stderr, "usage: force9p DIR [PORT]\n"), 2;
    struct sockaddr_vm at = {.svm_family = AF_VSOCK, .svm_cid = VMADDR_CID_ANY, .svm_port = argc > 2 ? atoi(argv[2]) : 7105};
    int s = socket(AF_VSOCK, SOCK_STREAM, 0);
    if (s < 0 || bind(s, (struct sockaddr *)&at, sizeof at) || listen(s, 1)) return perror("force9p: listen"), 1;
    int fd = accept(s, NULL, NULL);
    if (fd < 0) return perror("force9p: accept"), 1;
    char options[128];
    snprintf(options, sizeof options, "trans=fd,rfdno=%d,wfdno=%d,version=9p2000.L,access=any,cache=none", fd, fd);
    if (mount("marker", argv[1], "9p", 0, options)) return perror("force9p: mount"), 1;
    printf("force9p: %s\n", argv[1]);
    return 0;
}
