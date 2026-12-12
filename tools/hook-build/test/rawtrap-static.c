// rawtrap-test.sh 가 정적으로 빌드해 훅의 exec 로 띄우는 프로그램 (#308).
// 훅이 실리지 않으니 물려받은 덫에 걸리면 처리기가 없어 SIGSYS 로 죽는다: 코드 주소가 덫 범위와 겹치는 것은
// 훅이 띄우지 않아야 하고, 겹치지 않는 것은 덫을 물려받고도 파일을 열 수 있어야 한다.
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

int main(void) {
    char line[256];
    int filters = -1, nnp = -1;
    FILE *f = fopen("/proc/self/status", "r"); // openat: 물려받은 필터가 보는 번호
    if (!f) { puts("static: /proc/self/status 를 못 엶"); return 1; }
    while (fgets(line, sizeof(line), f)) {
        sscanf(line, "Seccomp_filters: %d", &filters);
        sscanf(line, "NoNewPrivs: %d", &nnp);
    }
    fclose(f);
    printf("static ok filters=%d nnp=%d\n", filters, nnp);
    return 0;
}
