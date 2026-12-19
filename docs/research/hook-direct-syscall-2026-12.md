# 훅을 거치지 않는 시스템 콜: 고른 방법과 버린 방법

2026-12-05 조사와 구현, 2026-12-20 Cortex 방식으로 옮김. 증상은 [F-37](../FINDINGS.md#f-37), 훅의 자리는 [ADR-0003](../adr/0003-proot-free-guest.md).
코드는 `tools/hook-build/pocketop/rawsys.c` (부르는 줄은 `patches/pocketop-rawsys.patch`), 시험은 `tools/hook-build/test/rawsys-test.sh` 다.

## 문제

게스트의 훅은 `LD_PRELOAD` 로 libc 함수를 감싸 게스트 경로를 rootfs 경로로 바꾼다. libc 를 거치지 않고 `svc #0` 을 바로 부르는 프로그램은 훅이 못 본다.

| 프로그램 | 경로가 바뀌나 |
|---|---|
| 동적 glibc (bash, git) | 된다 |
| 정적 Go (gh) | 된다. 상류 훅이 처음 띄울 때 `Syscall6` 을 고친다. `DDNATV_BINDS` 로 묶은 자리와 `uname` 은 빠진다 |
| Bun 으로 만든 동적 실행 파일 (Claude Code) | 일부만. `openat`·`newfstatat`·`faccessat` 을 rustix 로 바로 부르는 자리가 491곳이다. 끄는 환경 변수는 없다 |
| 정적 glibc·musl·Rust | 안 된다. 훅이 실리지 않는다. 프로그램마다 껍데기로 푼다 |

## 고른 방법: 메모리에서 svc 를 분기로 바꾸기 (Cortex 의 방식, 12-20 부터)

Cortex (https://github.com/ssfuisu/cortex, Apache-2.0) 가 1.30.6~1.30.8 에서 만든 `bun_syscalls.c` 를 옮겼다.
DroidDeck 의 훅은 Cortex 의 훅에서 갈라져 나와 부르는 함수가 거의 같다.

1. 훅이 실린 동적 프로그램마다, 생성자가 주 실행 파일의 실행 세그먼트에서 `svc #0` 을 찾는다. 그 앞에서 x8 을 처음 쓰는 명령이
   `movz x8, #번호` 고 그 번호가 경로를 받는 시스템 콜이면 고칠 자리다. dlopen 한 라이브러리도 같게 본다 (Bun 의 `.node` 모듈).
2. 그런 자리가 든 4 KiB 쪽만 익명 사본으로 바꿔 끼운다 (`mremap`). 파일에서 온 쪽을 고치는 `execmod` 는 SELinux 가 앱에 허락하지 않는다.
3. svc 를 스텁으로 가는 `b` 로 바꾼다. 스텁은 레지스터를 모두 지키고, 번호가 경로 호출이면 훅의 래퍼(libc 를 거친 호출이 지나는 그
   함수)를 부르고, 아니면 svc 를 그대로 부른다.
4. 찾은 자리는 파일의 확장 속성 `user.pocketop.rawsvc` 에 크기·시각과 함께 적는다. 같은 파일은 다음부터 훑지 않는다.

Cortex 와 다른 곳과 까닭은 `rawsys.c` 머리에 있다. 큰 것만:
- **스텁 자리를 자리 묶음마다 찾는다.** `b` 는 ±128MB 만 닿는다. Claude Code 2.1.353 의 코드는 367MB 에 퍼져 있어 Cortex 처럼 프로그램
  앞뒤에 한 곳만 찾으면 자리가 없고 아무것도 고치지 않는다.
- **번호를 더 멀리 읽는다.** Cortex 는 svc 앞 8 명령만 본다. Claude Code 의 lstat 한 자리는 번호를 쓴 뒤 `tbnz` 로 건너온다.
  64 명령까지 보고, 블록이 `b`·`ret` 로 끊기면 그 블록으로 오는 분기 앞에서 읽는다. 2.1.345~2.1.353 에서 못 읽은 경로 자리는 없다.
- **Bun 의 getcwd 는 커널에 그대로 넘긴다.** Claude Code 는 작업 폴더 이름으로 지난 대화를 찾는다 (`--resume`, `getcwd.c`).
- **openat2 는 전처럼 `-ENOSYS`.** Bun 이 openat 으로 다시 부른다.

**덫과 견줘**
| | 덫 (~12-20) | svc 바꾸기 (12-20~) |
|---|---|---|
| 받는 프로그램 | Bun 노트가 있는 PIE 아닌 실행 파일 | AArch64 동적 프로그램 모두와 dlopen 한 라이브러리 (Go 는 gosys 가 따로) |
| 받는 시스템 콜 | openat, newfstatat, faccessat, faccessat2, openat2(ENOSYS) | 그 다섯과 fstat, statx, readlinkat, mkdirat, unlinkat, renameat(2), linkat, symlinkat, fchmodat(2), fchownat, utimensat, *xattr, getcwd, chdir, truncate 등 34개 (`rawsys_handles`) |
| Claude Code 2.1.353 의 자리 | 211 (openat 103, newfstatat 100, faccessat 6, openat2 2. fstat 은 안 받음) | 325 (그 211 과 fstat 114) |
| 자손에게 | 필터와 `no_new_privs` 를 물려줌, 정적 프로그램이 범위와 겹치면 못 띄움 | 아무것도 물려주지 않음 |
| 한 번의 값 (이 서버, fstat) | 330ns | 400ns (래퍼 값이 커서 덫과 비슷하다. newfstatat 은 4.0µs → 2.0µs) |
| 띄울 때 | 필터 하나 | 자리 찾기와 쪽 바꾸기. Claude Code 는 처음 한 번 훑고(이 서버 약 0.7초) 다음부터 적어 둔 자리로 약 10ms 더 |
| 쓰는 메모리 | 없음 | 고친 쪽만큼 (Claude Code 는 134쪽, 약 0.5MB) |

## 버린 방법

| 방법 | 까닭 |
|---|---|
| 그 프로그램의 코드 범위에만 거는 seccomp 덫 (12-05~12-20 에 썼다) | Bun 노트가 있는 PIE 아닌 실행 파일만 받는다. 필터와 `no_new_privs` 가 모든 자손에게 물려가 뗄 수 없고, 코드가 31MiB 를 넘는 PIE 아닌 정적 프로그램은 범위와 겹쳐 띄울 수 없었다. SIGSYS 처리기는 `SA_NODEFER` 로 달아야 했다. 상류(Cortex)가 svc 바꾸기로 풀어 그쪽을 따랐다 |
| 실행 파일을 고쳐 쓰기 | 덧붙일 틈이 없고 판마다 다시 해야 한다 |
| Syscall User Dispatch | arm64 리눅스에 없다 |
| `SECCOMP_RET_USER_NOTIF` | 감독 프로세스가 대신 열어 fd 를 넘겨야 한다. 호출마다 문맥이 두 번 바뀌고, 감독이 죽으면 다 실패한다 |
| ptrace (proot 방식) | 호출마다 느리고 `strace`·`gdb` 를 못 붙인다. proot 를 쓰지 않기로 한 까닭과 같다 |
| `HOME` 등을 진짜 경로로 주는 껍데기 | 홈과 임시 폴더 밖의 절대 경로는 여전히 실패한다 |
| npm 판으로 피하기 | 같은 네이티브 바이너리를 받는다 |

## 새 판이 나오면

- `tools/hook-build/count-svc.py <실행 파일>` 이 `svc` 자리를 센다. 번호를 못 읽은 svc 나 훅이 맡지 않는 경로 시스템 콜이 있으면 1 로 끝난다.
  자리 고르는 법은 `rawsys.c` 와 같게 두고, 받는 번호는 `rawsys_handles` 에서 읽는다.
- `DDNATV_RAW_LOG=<절대 경로>` 는 고친 자리 수(`patch <이름> sites=… areas=… cached=… ok=…`)와 걸린 호출을 한 줄씩 적는다.
  경로는 훅이 바꾸지 않는다 (호스트 경로). `DDNATV_RAW_PATHS=0` 은 아무것도 고치지 않는다.
- `strace` 에서 걸린 호출은 훅이 다시 부른 rootfs 경로의 호출 한 줄로 보인다.
- 일부러 훅을 비켜 가려는 시험 코드는 svc 앞에 `mov x8, #번호` 를 두지 않는다 (`noinline` 함수로 번호를 넘긴다, `test/openat2-test.c`).
