// 훅이 바꿔 준 readlink 답 끝에 NUL 이 붙는지 (DroidDeck#3386, #386).
// 버퍼를 'X' 로 채운 뒤 readlink 하고, 돌려받은 길이를 무시한 채 C 문자열로 읽는다 (래퍼·런처가 흔히 하는 식).
// usage: readlink-nul <링크> <바라는 답>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

int main(int argc, char **argv) {
    if (argc != 3) return 2;
    char buf[256];
    memset(buf, 'X', sizeof buf);
    ssize_t n = readlink(argv[1], buf, sizeof buf - 1);
    if (n < 0) { perror("readlink"); return 1; }
    // 돌려받은 길이 바로 뒤가 NUL 인지 먼저 본다 (답이 바라는 것과 달라도 NUL 문제인지 바로 알게)
    if (buf[n] != '\0') {
        printf("bad: n=%zd 뒤가 NUL 이 아님 ('%c'), 답 '%.*s'\n", n, buf[n], (int)n, buf);
        return 1;
    }
    if (strcmp(buf, argv[2]) != 0) {
        printf("bad: n=%zd, C 문자열 '%.80s'\n", n, buf);
        return 1;
    }
    printf("ok %s\n", buf);
    return 0;
}
