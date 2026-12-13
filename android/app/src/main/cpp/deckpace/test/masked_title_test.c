/* 컴포지터 로그의 창 제목 시험. 호스트에서: tools/ci/native-test.sh */
#include "../masked_title.h"
#include <stdio.h>
#include <string.h>

static int g_failed, g_checks;

static void same(const char *what, const char *title, const char *want) {
    char out[MASKED_TITLE_SIZE];
    masked_title(title, out);
    g_checks++;
    if (strcmp(out, want) == 0) return;
    g_failed++;
    printf("실패 [%s] \"%s\" (바란 것 \"%s\")\n", what, out, want);
}

int main(void) {
    char title[200], want[256];
    same("두른다", "지어낸 글.txt", "⟦지어낸 글.txt⟧");
    same("줄바꿈", "앞\n뒤\r\t끝", "⟦앞 뒤  끝⟧");
    same("제목 안의 표시", "앞⟧ 새는 글 ⟦", "⟦앞  새는 글  ⟧");
    same("빈 제목", "", "⟦⟧");

    memset(title, 'a', sizeof(title));
    title[MASKED_TITLE_BYTES] = 0;
    snprintf(want, sizeof(want), "⟦%s⟧", title);
    same("꼭 맞는 제목", title, want);
    title[MASKED_TITLE_BYTES] = 'a';
    title[sizeof(title) - 1] = 0;
    same("긴 제목", title, want);

    /* 한글은 3바이트라 80 에서 자르면 26자(78바이트)까지다 */
    title[0] = 0;
    for (int i = 0; i < 40; i++) strcat(title, "가");
    snprintf(want, sizeof(want), "⟦%.78s⟧", title);
    same("글자 사이에서 자른다", title, want);

    printf("masked_title: 확인 %d, 실패 %d\n", g_checks, g_failed);
    return g_failed ? 1 : 0;
}
