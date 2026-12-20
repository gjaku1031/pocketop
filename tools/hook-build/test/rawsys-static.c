// rawsys-test.sh 가 정적으로 빌드해 훅의 exec 로 띄우는 프로그램. 훅이 실리지 않는다.
// 덫 방식(pocketop-308) 때는 Bun 프로세스가 단 seccomp 필터와 no_new_privs 가 모든 자손에 물려가, 코드가 덫 범위와 겹치는
// 정적 프로그램은 띄우지 못했다. 이제 훅은 덫(pocketop/rawtrap.c)을 켜지 않으면 필터를 달지 않는다: 어떤 주소의 정적 프로그램이든 돌고, 물려받은 필터가 없다.
// 덫을 켠 프로세스가 띄우면 필터 하나와 no_new_privs 를 물려받은 채 돈다 (걸리는 범위는 라이브러리 하나라 겹치지 않는다).
#include <stdio.h>

int main(void) {
    char line[256];
    int filters = -1, nnp = -1;
    FILE *f = fopen("/proc/self/status", "r");
    if (!f) { puts("static: /proc/self/status 를 못 엶"); return 1; }
    while (fgets(line, sizeof(line), f)) {
        sscanf(line, "Seccomp_filters: %d", &filters);
        sscanf(line, "NoNewPrivs: %d", &nnp);
    }
    fclose(f);
    printf("static ok filters=%d nnp=%d\n", filters, nnp);
    return 0;
}
