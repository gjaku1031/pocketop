// SPDX-License-Identifier: MIT
/*
 * swap_race <스레드> <스레드마다 MB> <초> [big]: 스왑 자리를 버리고 다시 쓰기를 섞으며 값을 확인한다.
 * big 이면 커널이 켜 둔 큰 쪽(pocketop-swap 의 16KB)을 쓰고 64KB 씩 만진다: 여러 쪽을 한 번에 내보내고 되찾는 길이 섞인다.
 * 그때는 먼저 16MB 를 통째로 내보냈다 되찾아, 폴트가 몇 번 났는지 back= 으로 적는다.
 * 메모리를 채우지 않는다: MADV_PAGEOUT 으로 제 쪽만 내보낸다. 쪽마다 (스레드, 쪽, 몇 번째) 로 만든 값이라
 * 옛 내용이 남아도, 새 내용이 0 으로 지워져도 드러난다.
 */
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <time.h>

#ifndef MADV_PAGEOUT
#define MADV_PAGEOUT 21
#endif
#define WORDS 512
static int pages, secs, big;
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
	if (!big) madvise(m, pages * 4096ul, MADV_NOHUGEPAGE);
	while (time(NULL) < end) {
		seed = mix(seed + 0x9e3779b97f4a7c15u);
		const int whole = big && seed >> 62, n = whole ? 16 : 1 + (seed >> 8) % 32, what = seed % 8; /* 넷에 셋은 64KB 를 통째로 */
		const int at = (seed >> 16) % (pages - n) & (whole ? ~15 : ~0);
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
static void whole(void)
{
	const size_t len = 16 << 20;
	char *m = mmap(NULL, len + 65536, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0), *p;
	struct rusage a, b;
	long wrong = 0;

	if (m == MAP_FAILED) { perror("mmap"); exit(2); }
	p = (char *)(((uintptr_t)m + 65535) & ~(uintptr_t)65535);
	for (size_t i = 0; i < len; i += 8) *(uint64_t *)(p + i) = mix(i) | 1;
	madvise(p, len, MADV_PAGEOUT);
	getrusage(RUSAGE_SELF, &a);
	for (size_t i = 0; i < len; i += 8) wrong += *(uint64_t *)(p + i) != (mix(i) | 1);
	getrusage(RUSAGE_SELF, &b);
	__atomic_fetch_add(&bad, wrong, __ATOMIC_RELAXED);
	printf("pages=%zu back=%ld\n", len / 4096, b.ru_majflt - a.ru_majflt);
	munmap(m, len + 65536);
}
int main(int argc, char **argv)
{
	pthread_t t[16];
	const int n = argc == 4 || argc == 5 ? atoi(argv[1]) : 0;

	if (n < 1 || n > 16) return 2;
	pages = atoi(argv[2]) * 256; secs = atoi(argv[3]); big = argc == 5;
	if (big) whole();
	for (int i = 0; i < n; i++) if (pthread_create(&t[i], NULL, run, (void *)(intptr_t)i)) return 2;
	for (int i = 0; i < n; i++) pthread_join(t[i], NULL);
	printf("checks=%lu bad=%lu\n", checks, bad);
	return bad != 0;
}
