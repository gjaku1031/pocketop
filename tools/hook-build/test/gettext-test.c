// 훅 아래에서 gettext 가 게스트의 번역을 찾는지 (pocketop#121). 시험은 gettext-test.sh.
// usage: gettext-test <어떻게> <폴더> <바라는 글>
//        gettext-test mo <파일> <원문> <번역>      번역 하나가 든 .mo 를 만든다 (msgfmt 가 없는 기계에서도 돌게)
#include <libintl.h>
#include <locale.h>
#include <malloc.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static int make_mo(const char *file, const char *id, const char *str) {
    static const char head[] = "Content-Type: text/plain; charset=UTF-8\n";
    uint32_t ids = 28 + 4 * 8, nid = strlen(id), nstr = strlen(str), nhead = sizeof head - 1;
    uint32_t h[] = { 0x950412de, 0, 2, 28, 28 + 2 * 8, 0, 0,
        0, ids, nid, ids + 1,                                        // 원문: 빈 글(머리)과 id
        nhead, ids + nid + 2, nstr, ids + nid + 2 + nhead + 1 };     // 번역
    FILE *f = fopen(file, "wb");
    if (!f) { perror(file); return 1; }
    fwrite(h, sizeof h, 1, f);
    fputc(0, f); fwrite(id, nid + 1, 1, f);
    fwrite(head, nhead + 1, 1, f); fwrite(str, nstr + 1, 1, f);
    return fclose(f) ? 1 : 0;
}

int main(int argc, char **argv) {
    if (argc == 5 && !strcmp(argv[1], "mo")) return make_mo(argv[2], argv[3], argv[4]);
    if (argc != 4) return 2;
    const char *how = argv[1], *dir = argv[2], *want = argv[3], *got = NULL;
    if (!setlocale(LC_ALL, "")) { puts("setlocale 실패"); return 1; }
    if (!strcmp(how, "bind")) {   // 흔한 길: bindtextdomain + textdomain + gettext
        char *r = bindtextdomain("pocketoptest", dir);
        if (!r || strcmp(r, dir)) { printf("bindtextdomain 의 답이 준 폴더가 아님: %s\n", r ? r : "NULL"); return 1; }
        r = bindtextdomain("pocketoptest", NULL);
        if (!r || strcmp(r, dir)) { printf("물었을 때의 답이 준 폴더가 아님: %s\n", r ? r : "NULL"); return 1; }
        textdomain("pocketoptest");
        got = gettext("hello");
    } else if (!strcmp(how, "dgettext")) {   // 라이브러리의 길 (KI18n, GTK)
        bindtextdomain("pocketoptest", dir);
        got = dgettext("pocketoptest", "hello");
    } else if (!strcmp(how, "switch")) {   // 폴더를 번갈아 바꾼다 (언어가 여럿인 KDE): 답은 늘 지금 폴더, 메모리는 늘지 않는다
        const char *dirs[] = { "/opt/none/locale", dir };
        char *first[2] = { bindtextdomain("pocketoptest", dirs[0]), bindtextdomain("pocketoptest", dirs[1]) };
        size_t before = mallinfo2().uordblks;
        for (int i = 0; i < 20000; i++) {
            char *r = bindtextdomain("pocketoptest", dirs[i % 2]), *asked = bindtextdomain("pocketoptest", NULL);
            if (!r || !asked || strcmp(r, dirs[i % 2]) || strcmp(asked, dirs[i % 2])) { printf("%d번째 답이 지금 폴더가 아님\n", i); return 1; }
        }
        size_t after = mallinfo2().uordblks;
        if (after > before + 4096) { printf("번갈아 바꾸니 %zu 바이트가 늘었다\n", after - before); return 1; }
        if (strcmp(first[0], dirs[0]) || strcmp(first[1], dirs[1])) { puts("처음에 받은 답이 바뀌었다"); return 1; }
        got = dgettext("pocketoptest", "hello");
    } else if (!strcmp(how, "unbound")) {   // 폴더를 주지 않으면 glibc 안에 박힌 /usr/share/locale
        char *r = bindtextdomain("pocketoptest", NULL);
        if (!r || strcmp(r, "/usr/share/locale")) { printf("주지 않았을 때의 답이 다름: %s\n", r ? r : "NULL"); return 1; }
        textdomain("pocketoptest");
        got = gettext("hello");
    } else if (!strcmp(how, "command")) {   // gettext 명령이 하는 대로: TEXTDOMAINDIR 이 있을 때만 폴더를 정한다
        const char *env = getenv("TEXTDOMAINDIR");
        if (env && env[0]) bindtextdomain("pocketoptest", env);
        got = dcgettext("pocketoptest", "hello", LC_MESSAGES);
    } else if (!strcmp(how, "strerror")) {   // glibc 자신의 글 (libc.mo)
        got = strerror(2);
    } else return 2;
    if (strcmp(got, want)) { printf("받은 글 '%s', 바라는 글 '%s'\n", got, want); return 1; }
    return 0;
}
