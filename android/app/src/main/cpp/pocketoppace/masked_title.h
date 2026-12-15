/*
 * 컴포지터 로그에 적을 창 제목 (ADR-0047 결정 3). 제목에는 열어 둔 문서나 사이트의 이름이 들어, Java 의 report/Masked 와 같은
 * 표시 ⟦ ⟧ 로 두른다: 폰의 로그에는 남고 문제 보고에서는 지워진다. 순수 계산이다. 시험: test/masked_title_test.c
 */
#ifndef POCKETOP_MASKED_TITLE_H
#define POCKETOP_MASKED_TITLE_H

/* 제목에서 적는 바이트. 받는 쪽의 줄(160바이트)에 닫는 표시와 프로그램 이름까지 들어가야 한다: 닫는 표시가 잘리면 줄의 나머지까지 지워진다 */
#define MASKED_TITLE_BYTES 80
/* 표시 둘(3바이트씩)과 끝의 0 까지 */
#define MASKED_TITLE_SIZE (MASKED_TITLE_BYTES + 7)

/* 긴 제목은 글자 사이에서 자른다. 줄바꿈 같은 제어 글자와 제목 안의 표시는 빈칸으로: 값이 표시 밖으로 새지 않게 */
void masked_title(const char *title, char out[MASKED_TITLE_SIZE]);

#endif
