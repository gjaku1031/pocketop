/* 터미널(ghostty)이 죽으면 죽은 자리를 로그에 남긴다 (#150).
 * 왜: 게스트 프로그램이 죽어도 안드로이드의 tombstone 이 남지 않고, 우분투의 ghostty 는 스스로 남기는 것이 없어 종료 코드 139 만 보인다.
 * 어떻게: 죽는 신호를 한 번 받아 자리(파일+오프셋)를 stderr 에 적고, 같은 신호로 그대로 죽는다: 끝나는 코드와 다시 띄우는 일은 전과 같다.
 *   줄머리 'pocketop-crash:' 는 문제 보고가 고르는 꼴이다 (report/LogPick). 파일은 이름만 적는다.
 *   오프셋을 함수 이름으로: gdb 나 addr2line 에 같은 판의 ghostty·라이브러리와 디버그 기호를 준다.
 * ghostty 에서만 켠다: 다른 프로그램은 제 처리기가 있거나(Chrome, KDE) 사람이 터미널에서 띄운 것이라 글이 끼어들면 안 된다.
 * 까닭을 찾아 #150 을 닫으면 지워도 된다. 시험은 tools/hook-build/test/crash-test.sh */
#include <execinfo.h>
#include <signal.h>
#include <stdio.h>
#include <sys/prctl.h>
#include <time.h>
#include <ucontext.h>

#define POCKETOP_CRASH_FRAMES 48
static const int pocketop_crash_signals[] = {SIGSEGV, SIGBUS, SIGILL, SIGFPE, SIGABRT};
static struct timespec pocketop_crash_start;
static int pocketop_crash_once;

static void pocketop_crash_line(const char *line, int n) {
  if (n > 0 && write(STDERR_FILENO, line, (size_t)n) < 0) { /* 적을 곳이 없다 */ }
}

static void pocketop_crash_frame(int n, void *pc) {
  Dl_info at;
  char line[256];
  if (dladdr(pc, &at) && at.dli_fname) {
    const char *name = strrchr(at.dli_fname, '/');
    pocketop_crash_line(line, snprintf(line, sizeof line, "pocketop-crash: #%d %.120s+0x%lx\n", n, name ? name + 1 : at.dli_fname,
                                   (unsigned long)((uintptr_t)pc - (uintptr_t)at.dli_fbase)));
  } else {
    pocketop_crash_line(line, snprintf(line, sizeof line, "pocketop-crash: #%d ?+0x%lx\n", n, (unsigned long)(uintptr_t)pc));
  }
}

static void pocketop_crash_handler(int sig, siginfo_t *info, void *ctx) {
  /* 적는 사이 다른 스레드도 죽으면 기다리게 한다: 먼저 죽은 것이 까닭이다 */
  if (__atomic_exchange_n(&pocketop_crash_once, 1, __ATOMIC_ACQ_REL)) for (;;) pause();
  /* 아래의 일은 신호 처리기에서 해도 된다고 정해진 것이 아니다 (깨진 힙, 쥔 채 죽은 잠금): 여기서 또 죽으면 그대로 죽고, 멈추면 3초 뒤 끝난다.
   * 터미널이 굳은 채 남는 것보다 기록을 잃는 편이 낫다 */
  for (size_t i = 0; i < sizeof pocketop_crash_signals / sizeof *pocketop_crash_signals; i++) signal(pocketop_crash_signals[i], SIG_DFL);
  signal(SIGALRM, SIG_DFL);
  sigset_t alarm_only;
  sigemptyset(&alarm_only);
  sigaddset(&alarm_only, SIGALRM);
  pthread_sigmask(SIG_UNBLOCK, &alarm_only, NULL);
  alarm(3);

  void *pc = NULL, *lr = NULL;
#ifdef __aarch64__
  const ucontext_t *u = ctx;
  pc = (void *)(uintptr_t)u->uc_mcontext.pc;
  lr = (void *)(uintptr_t)u->uc_mcontext.regs[30];
#endif
  char thread[17] = "", line[256];
  prctl(PR_GET_NAME, thread);
  struct timespec now;
  clock_gettime(CLOCK_MONOTONIC, &now);
  long day = (long)(time(NULL) % 86400);   /* localtime 은 잠금을 쥔다 */
  pocketop_crash_line(line, snprintf(line, sizeof line, "pocketop-crash: %s 신호 %d (코드 %d) 주소 0x%lx, 스레드 %s, 뜬 지 %ld초, UTC %02ld:%02ld:%02ld\n",
                                 program_invocation_short_name, sig, info->si_code, (unsigned long)(uintptr_t)info->si_addr, thread,
                                 (long)(now.tv_sec - pocketop_crash_start.tv_sec), day / 3600, day / 60 % 60, day % 60));
  /* 자리와 부른 곳부터: 스택을 되짚다 죽어도 이 둘은 남는다 */
  pocketop_crash_frame(0, pc);
  pocketop_crash_frame(1, lr);
  pocketop_crash_line("pocketop-crash: 되짚은 스택\n", (int)sizeof "pocketop-crash: 되짚은 스택\n" - 1);
  void *frames[POCKETOP_CRASH_FRAMES];
  int n = backtrace(frames, POCKETOP_CRASH_FRAMES), from = 0;
  for (int i = 0; i < n; i++) if (frames[i] == pc) { from = i; break; }   /* 그 앞은 이 처리기다 */
  for (int i = from; i < n; i++) pocketop_crash_frame(i - from, frames[i]);
  raise(sig);   /* 지금은 막혀 있고, 돌아가는 순간 그 신호로 죽는다 */
}

__attribute__((constructor)) static void pocketop_crash_init(void) {
  if (strcmp(program_invocation_short_name, "ghostty") != 0) return;
  clock_gettime(CLOCK_MONOTONIC, &pocketop_crash_start);
  void *warm[1];
  backtrace(warm, 1);   /* 처음 부를 때 libgcc 를 연다: 죽은 뒤에 하지 않게 */
  for (size_t i = 0; i < sizeof pocketop_crash_signals / sizeof *pocketop_crash_signals; i++) {
    struct sigaction old, sa;
    if (sigaction(pocketop_crash_signals[i], NULL, &old) != 0 || (old.sa_flags & SA_SIGINFO) || old.sa_handler != SIG_DFL) continue;
    memset(&sa, 0, sizeof sa);
    sa.sa_sigaction = pocketop_crash_handler;
    sa.sa_flags = SA_SIGINFO | SA_ONSTACK;
    sigemptyset(&sa.sa_mask);
    sigaction(pocketop_crash_signals[i], &sa, NULL);
  }
}
