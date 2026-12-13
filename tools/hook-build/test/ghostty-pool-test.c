// ghostty-pool-test.sh 가 ghostty 라는 이름으로 빌드해 돌린다: 우분투의 ghostty 1.3.0 이 쓰기 칸을 늘리는 셈과 같은 기계어를 갖고, 32칸에서 얼마로 늘리는지 적는다.
// -DUNKNOWN 이면 한쪽의 둘째 자리가 없는, -DNONE 이면 하나도 없는 모르는 꼴이다. -DSPLIT 이면 네 자리가 두 쪽에 걸친다
#include <stdio.h>

#define GROW(second) \
    "mov x8, #32\n " FIRST "\n add x10, x9, #0x20\n clz x11, x10\n eor x12, x11, #0x3f\n mov x13, x9\n" \
    ".rept 70\n nop\n .endr\n" second "\n"
#ifdef NONE
#define FIRST "add x9, x8, x8"
#else
#define FIRST "lsl x9, x8, #1"
#endif
#define SECOND "lsl x9, x8, #1"
#ifdef UNKNOWN
#define LAST "add x9, x8, x8"
#else
#define LAST SECOND
#endif
#ifdef SPLIT
// 쪽의 끝 25 명령 앞에서 시작한다: 첫 자리는 앞 쪽, 나머지 셋은 뒤 쪽
#define PLACE ".p2align 12\n .rept 999\n nop\n .endr\n"
#else
#define PLACE ""
#endif

__attribute__((noinline)) static void grow(long out[4]) {
    __asm__ volatile(
        PLACE GROW(SECOND) "stp x13, x9, [%0]\n"
        GROW(LAST) "stp x13, x9, [%0, #16]\n"
        : : "r"(out) : "x8", "x9", "x10", "x11", "x12", "x13", "memory");
}

int main(void) {
    long n[4];
    grow(n);
    // 같은 쪽의 다른 명령이 그대로인지: 고친 쪽에서 이어서 돈다
    printf("%ld %ld %ld %ld\n", n[0], n[1], n[2], n[3]);
    return 0;
}
