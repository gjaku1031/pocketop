/* 컴포지터 wl_clipboard.c 의 clipboard_host_text 시험 (Pocketop 의 것). 데스크탑에서 A 를 복사한 뒤 폰에서 B, 다시 A 를 복사하면
 * 데스크탑도 A 여야 한다: 데스크탑이 준 글(메아리 막기)은 폰의 다른 글이 들어온 뒤에는 더 기억하지 않는다. */
#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum owner { OWNER_NONE, OWNER_CLIENT, OWNER_HOST };
struct source { int id; };
struct reader { int id; };
static enum owner g_owner;
static struct source *g_src;
static struct reader *g_reader;
static char *g_host_text, *g_last_guest_text;
static size_t g_host_len, g_last_guest_len;
static int g_host_secret;
static int broadcasts, cancelled;
static void source_send_cancelled(struct source *s) { cancelled++; }
static void reader_discard(struct reader *r) { g_reader = NULL; }
static void broadcast_selection(void) { broadcasts++; }
static void droiddeck_log(const char *tag, const char *fmt, ...) { }

#include "clipboard_host_text.inc"

static void phone(const char *t) { clipboard_host_text(strdup(t), strlen(t), 0); }

/* set_selection 과 reader_finish 가 남기는 것: 데스크탑의 프로그램이 t 를 복사했다 */
static struct source desktop_source;
static void desktop(const char *t) {
    free(g_host_text);
    g_host_text = NULL;
    g_host_len = 0;
    g_src = &desktop_source;
    g_owner = OWNER_CLIENT;
    free(g_last_guest_text);
    g_last_guest_text = strdup(t);
    g_last_guest_len = strlen(t);
}

static int holds(const char *t) { return g_owner == OWNER_HOST && g_host_len == strlen(t) && !memcmp(g_host_text, t, g_host_len); }

int main(void) {
    phone("B");
    assert(holds("B") && broadcasts == 1);
    phone("B"); /* 같은 글은 한 번 */
    assert(broadcasts == 1);

    desktop("A");
    phone("A"); /* 방금 데스크탑이 준 글의 메아리: 데스크탑의 것을 그대로 둔다 */
    assert(g_owner == OWNER_CLIENT && cancelled == 0 && broadcasts == 1);

    phone("B");
    assert(holds("B") && cancelled == 1 && broadcasts == 2);
    phone("A"); /* 폰에서 A 를 다시 복사했다: 이제는 메아리가 아니다 */
    assert(holds("A") && broadcasts == 3);

    free(g_host_text);
    free(g_last_guest_text);
    puts("clipboard_host_text_test: 통과");
    return 0;
}
