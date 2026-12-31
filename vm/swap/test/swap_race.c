// SPDX-License-Identifier: MIT
/*
 * swap_race <스레드> <스레드마다 MB> <초>: 스왑 자리를 버리고 다시 쓰기를 섞으며 값을 확인한다.
 * 메모리를 채우지 않는다: MADV_PAGEOUT 으로 제 쪽만 내보낸다. 쪽마다 (스레드, 쪽, 몇 번째) 로 만든 값이라
 * 옛 내용이 남아도, 새 내용이 0 으로 지워져도 드러난다.
 */
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <time.h>

#ifndef MADV_PAGEOUT
#define MADV_PAGEOUT 21
#endif
#define WORDS 512
static int pages, secs;
static unsigned long checks, bad;

static uint64_t mix(uint64_t x)
{
	x = (x ^ (x >> 30)) * 0xbf58476d1ce4e5b9u;
	x = (x ^ (x >> 27)) * 0x94d049bb133111ebu;
	return x ^ (x >> 31);
}
static uint64_t word(int id, int page, uint32_t gen, int i)
{
	return gen ? mix(((uint64_t)id << 56) ^ ((uint64_t)page << 36) ^ ((uint64_t)gen << 10) ^ (uint64_t)i) | 1 : 0;
}
static void *run(void *arg)
{
	const int id = (int)(intptr_t)arg;
	uint64_t *m = mmap(NULL, pages * 4096ul, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
	uint32_t *gen = calloc(pages, sizeof *gen), next = 1;
	uint64_t seed = 0x9e3779b97f4a7c15u * (id + 1);
	const time_t end = time(NULL) + secs;

	if (m == MAP_FAILED || !gen) { perror("mmap"); exit(2); }
	madvise(m, pages * 4096ul, MADV_NOHUGEPAGE);
	while (time(NULL) < end) {
		seed = mix(seed + 0x9e3779b97f4a7c15u);
		const int n = 1 + (seed >> 8) % 32, at = (seed >> 16) % (pages - n), what = seed % 8;
		uint64_t *p = m + (size_t)at * WORDS;

		if (what < 3) { /* 새로 쓰고 바로 내보낸다: 방금 버려진 자리로 가기 쉽다 */
			for (int k = 0; k < n; k++) {
				gen[at + k] = next++;
				for (int i = 0; i < WORDS; i++) p[k * WORDS + i] = word(id, at + k, gen[at + k], i);
			}
			madvise(p, n * 4096ul, MADV_PAGEOUT);
		} else if (what == 3) { /* 읽지 않고 버린다 */
			madvise(p, n * 4096ul, MADV_DONTNEED);
			for (int k = 0; k < n; k++) gen[at + k] = 0;
		} else { /* 다시 읽어 확인하고, 반은 다시 내보낸다 */
			for (int k = 0; k < n; k++) {
				int wrong = -1;
				for (int i = 0; i < WORDS; i++) if (p[k * WORDS + i] != word(id, at + k, gen[at + k], i)) { wrong = i; break; }
				__atomic_add_fetch(&checks, 1, __ATOMIC_RELAXED);
				if (wrong >= 0 && __atomic_fetch_add(&bad, 1, __ATOMIC_RELAXED) < 5)
					printf("다름: 스레드 %d 쪽 %d 번째 %u 값 %llx\n", id, at + k, gen[at + k], (unsigned long long)p[k * WORDS + wrong]);
			}
			if (what < 6) madvise(p, n * 4096ul, MADV_PAGEOUT);
		}
	}
	for (int k = 0; k < pages; k++) /* 끝에 모두 한 번 */
		for (int i = 0; i < WORDS; i++) if (m[(size_t)k * WORDS + i] != word(id, k, gen[k], i)) { __atomic_fetch_add(&bad, 1, __ATOMIC_RELAXED); break; }
	return NULL;
}
int main(int argc, char **argv)
{
	pthread_t t[16];
	const int n = argc == 4 ? atoi(argv[1]) : 0;

	if (n < 1 || n > 16) return 2;
	pages = atoi(argv[2]) * 256; secs = atoi(argv[3]);
	for (int i = 0; i < n; i++) if (pthread_create(&t[i], NULL, run, (void *)(intptr_t)i)) return 2;
	for (int i = 0; i < n; i++) pthread_join(t[i], NULL);
	printf("checks=%lu bad=%lu\n", checks, bad);
	return bad != 0;
}
