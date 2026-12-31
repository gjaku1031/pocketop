/*
 * 창 시험의 PID 1 (vm/kernel/test-qemu.sh). 커널에게 받은 창의 자리를 적고, 남은 메모리를 거의 다 써서
 * 할당기가 창의 페이지를 내줄 기회를 만든 뒤, 호스트와 창으로 한 번씩 주고받고 끈다.
 */
#define _GNU_SOURCE
#include <fcntl.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/reboot.h>
#include <unistd.h>

#define GO 0x600DF00Du

static unsigned long long number(const char *path)
{
	char buf[32] = "";
	unsigned long long v = 0;
	FILE *f = fopen(path, "r");

	if (f && fgets(buf, sizeof(buf), f))
		sscanf(buf, "%llx", &v);
	if (f)
		fclose(f);
	return v;
}

/* 커널이 메모리 부족을 부르기까지 남은 것과, CPU 마다의 묶음에 있어 거기에 들지 않는 빈 페이지 (KB) */
static void room(void)
{
	char line[256];
	long v, left = 0, held = 0;
	FILE *f = fopen("/proc/zoneinfo", "r");

	while (f && fgets(line, sizeof(line), f)) {
		if (sscanf(line, " pages free %ld", &v) == 1)
			left += v;
		else if (sscanf(line, " min %ld", &v) == 1)
			left -= v;
		else if (sscanf(line, " count: %ld", &v) == 1)
			held += v;
	}
	if (f)
		fclose(f);
	printf("T|room|%ld|%ld\n", left * 4, held * 4);
}

/*
 * 남은 메모리에서 24MB 만 두고 모두 쓰고 되읽는다. 됐으면 0.
 * CPU 하나에 묶고 쓴다: 옮겨 다니면 떠난 CPU 의 묶음에 빈 페이지가 수십 MB 까지 남는데, 커널은 그것을 거두지 않고
 * 메모리 부족으로 멈춘다.
 */
static int hog(void)
{
	char line[128];
	unsigned long kb = 0;
	FILE *f = fopen("/proc/meminfo", "r");

	while (f && fgets(line, sizeof(line), f))
		if (sscanf(line, "MemAvailable: %lu", &kb) == 1)
			break;
	if (kb < 65536)
		return 1;
	cpu_set_t one;
	CPU_ZERO(&one);
	CPU_SET(0, &one);
	if (sched_setaffinity(0, sizeof(one), &one))
		return 4;
	uint64_t n = (kb - 24576) / 4 * 4096 / 8;
	uint64_t *p = mmap(NULL, n * 8, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
	if (p == MAP_FAILED)
		return 2;
	for (uint64_t i = 0; i < n; i += 8)
		p[i] = i ^ 0x5AFE5AFE5AFE5AFEull;
	room();
	for (uint64_t i = 0; i < n; i += 8)
		if (p[i] != (i ^ 0x5AFE5AFE5AFE5AFEull))
			return 3;
	return munmap(p, n * 8);
}

int main(void)
{
	mount("devtmpfs", "/dev", "devtmpfs", 0, NULL);
	mount("proc", "/proc", "proc", 0, NULL);
	mount("sysfs", "/sys", "sysfs", 0, NULL);
	int console = open("/dev/console", O_RDWR);
	for (int i = 0; i < 3; i++)
		dup2(console, i);
	setvbuf(stdout, NULL, _IONBF, 0);

	unsigned long long start = number("/sys/class/misc/pocketop-window/start");
	unsigned long long size = number("/sys/class/misc/pocketop-window/size");
	int fd = open("/dev/pocketop-window", O_RDWR | O_CLOEXEC);
	printf("\nT|window|%#llx,%#llx|%s\n", start, size, fd < 0 ? "none" : "open");
	printf("T|hog|%d\n", hog());

	uint32_t *win = fd < 0 ? MAP_FAILED : mmap(NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
	if (win != MAP_FAILED) {
		void *over = mmap(NULL, size + 4096, PROT_READ, MAP_SHARED, fd, 0);
		void *own = mmap(NULL, size, PROT_READ, MAP_PRIVATE, fd, 0);
		printf("T|mmap|%s\n", over == MAP_FAILED && own == MAP_FAILED ? "ok" : "넘치거나 사적인 매핑을 받아 줌");
		printf("T|ready\n");
		while (__atomic_load_n(win, __ATOMIC_ACQUIRE) != GO)
			usleep(10000);
		for (uint64_t i = 0; i < size / 4; i++)
			win[i] = (uint32_t)i * 0x9E3779B1u;
		printf("T|filled\n");
	}
	printf("T|done\n");
	sync();
	reboot(RB_POWER_OFF);
	for (;;)
		pause();
}
