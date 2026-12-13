/* 컴포지터 로그에 적을 창 제목. 설명은 masked_title.h */
#include "masked_title.h"
#include <string.h>

/* UTF-8 바이트로 적는다: report/Masked.java 의 OPEN·CLOSE 와 같은 글자다 */
static const char OPEN[] = "\xe2\x9f\xa6", CLOSE[] = "\xe2\x9f\xa7";

void masked_title(const char *title, char out[MASKED_TITLE_SIZE]) {
    size_t n = strnlen(title, MASKED_TITLE_BYTES + 1);
    if (n > MASKED_TITLE_BYTES) {
        n = MASKED_TITLE_BYTES;
        while (n > 0 && ((unsigned char)title[n] & 0xc0) == 0x80) n--; /* 글자의 가운데다 */
    }
    char *to = out;
    memcpy(to, OPEN, 3);
    to += 3;
    for (size_t i = 0; i < n; i++) {
        if (n - i >= 3 && (memcmp(title + i, OPEN, 3) == 0 || memcmp(title + i, CLOSE, 3) == 0)) {
            *to++ = ' ';
            i += 2;
        } else {
            *to++ = (unsigned char)title[i] < 0x20 || title[i] == 0x7f ? ' ' : title[i];
        }
    }
    memcpy(to, CLOSE, 4);
}
