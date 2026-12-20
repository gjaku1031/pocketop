# 훅을 거치지 않는 시스템 콜: 고른 방법과 버린 방법

2026-12-05 조사와 구현, 2026-12-20 Cortex 방식으로 옮김. 증상은 [F-37](../FINDINGS.md#f-37), 훅의 자리는 [ADR-0003](../adr/0003-proot-free-guest.md).
코드는 `tools/hook-build/pocketop/rawsys.c` (부르는 줄은 `patches/pocketop-rawsys.patch`), 시험은 `tools/hook-build/test/rawsys-test.sh` 다.

## 문제

게스트의 훅은 `LD_PRELOAD` 로 libc 함수를 감싸 게스트 경로를 rootfs 경로로 바꾼다. libc 를 거치지 않고 `svc #0` 을 바로 부르는 프로그램은 훅이 못 본다.

| 프로그램 | 경로가 바뀌나 |
|---|---|
| 동적 glibc (bash, git) | 된다 |
| 정적 Go (gh) | 된다. 상류 훅이 처음 띄울 때 `Syscall6` 을 고친다. `DDNATV_BINDS` 로 묶은 자리와 `uname` 은 빠진다 |
| dlopen 한 Go 라이브러리 (`-buildmode=c-shared`, Electron·Node 의 네이티브 모듈) | 12-21 부터 된다 (아래). 그 전에는 Go 의 `os.MkdirAll`·`os.CreateTemp` 가 게스트 경로 그대로 커널에 가 실패했다. Go 코드 안의 sqlite(cgo, libc) 는 전부터 됐다 |
| Bun 으로 만든 동적 실행 파일 (Claude Code) | 일부만. `openat`·`newfstatat`·`faccessat` 을 rustix 로 바로 부르는 자리가 491곳이다. 끄는 환경 변수는 없다 |
| 정적 glibc·musl·Rust | 안 된다. 훅이 실리지 않는다. 프로그램마다 껍데기로 푼다 |

## 고른 방법: 메모리에서 svc 를 분기로 바꾸기 (Cortex 의 방식, 12-20 부터)

Cortex (https://github.com/ssfuisu/cortex, Apache-2.0) 가 1.30.6~1.30.8 에서 만든 `bun_syscalls.c` 를 옮겼다.
DroidDeck 의 훅은 Cortex 의 훅에서 갈라져 나와 부르는 함수가 거의 같다.

1. 훅이 실린 동적 프로그램마다, 생성자가 주 실행 파일의 실행 세그먼트에서 `svc #0` 을 찾는다. 그 앞에서 x8 을 처음 쓰는 명령이
   `movz x8, #번호` 고 그 번호가 경로를 받는 시스템 콜이면 고칠 자리다. dlopen 한 라이브러리도 같게 본다 (Bun 의 `.node` 모듈).
   dlopen 뒤에는 새 라이브러리를 `dlopen(RTLD_NOLOAD)` 로 붙잡은 뒤 고친다: 다른 스레드가 그 사이 내려도 풀린 메모리를 읽지 않는다.
2. 그런 자리가 든 4 KiB 쪽만 익명 사본으로 바꿔 끼운다 (`mremap`). 파일에서 온 쪽을 고치는 `execmod` 는 SELinux 가 앱에 허락하지 않는다.
3. svc 를 스텁으로 가는 `b` 로 바꾼다. 스텁은 레지스터를 모두 지키고, 번호가 경로 호출이면 훅의 래퍼(libc 를 거친 호출이 지나는 그
   함수)를 부르고, 아니면 svc 를 그대로 부른다.
4. 찾은 자리는 파일의 확장 속성 `user.pocketop.rawsvc` 에 크기·시각과 함께 적는다. 같은 파일은 다음부터 훑지 않는다.

Cortex 와 다른 곳과 까닭은 `rawsys.c` 머리에 있다. 큰 것만:
- **스텁 자리를 자리 묶음마다 찾는다.** `b` 는 ±128MB 만 닿는다. Claude Code 2.1.353 의 코드는 367MB 에 퍼져 있어 Cortex 처럼 프로그램
  앞뒤에 한 곳만 찾으면 자리가 없고 아무것도 고치지 않는다.
- **번호를 더 멀리 읽는다.** Cortex 는 svc 앞 8 명령만 본다. Claude Code 의 lstat 한 자리는 번호를 쓴 뒤 `tbnz` 로 건너온다.
  64 명령까지 보고, 블록이 `b`·`ret` 로 끊기면 그 블록으로 오는 분기 앞에서 읽는다. 2.1.345~2.1.353 에서 못 읽은 경로 자리는 없다.
- **Bun 실행 파일에서는 번호가 레지스터로 오는 svc 도 고친다.** `mov x8, xN … svc` 는 인라인되지 않은 `syscall(번호, …)` 꼴이다
  (Bun 1.5 의 `syscall_at` 이 이렇게 될 수 있다). 스텁이 실행할 때의 x8 로 가르므로 번호를 몰라도 틀리게 돌지 않는다. 덫이 번호와
  상관없이 받던 것을 잇는다. Bun 밖에서는 하지 않는다: 일부러 훅을 비켜 가는 코드가 있고, 코드 세그먼트 안의 자료를 svc 로 잘못
  고를 때 거르는 힘이 movz 규칙보다 약하다. 메모리에서 번호를 읽는 svc(`ldr x8, …`)는 어디서도 고치지 않고 알림만 남긴다.
- **다 읽지 못한 라이브러리는 고치지 않는다.** dlopen 한 라이브러리에서 번호를 못 읽은 svc 가 고칠 자리보다 많으면 한 명령도
  바꾸지 않는다 (12-21, 이름을 보던 것을 이 규칙으로). 제 코드를 지키는 모듈은 번호를 감춰 부르고, 읽힌 한 자리를 고치면 멈췄다
  (보호된 영상을 푸는 모듈: 읽은 자리 1, 못 읽은 svc 841). 읽은 자리가 더 많은 라이브러리는 전처럼 고친다 (Rust 네이티브 모듈에
  statx 네 자리와 못 읽은 svc 하나가 섞인 것이 있다). `count-svc.py <라이브러리>` 가 같은 규칙으로 알려 준다.
- **고치지 못한 라이브러리는 덫으로 받을 수 있다 (기본 꺼짐).** 번호를 못 읽은 svc 가 남은 라이브러리의 코드 범위에만 seccomp
  필터를 걸고(`SECCOMP_RET_TRAP`), SIGSYS 처리기가 고쳐 쓴 자리와 같은 함수로 넘긴다. 코드는 한 글자도 바뀌지 않는다. 다시 부를 때는
  여섯째 인자에 표시를 달아 필터를 지난다 (상류 `clockshift.c` 의 방식). `pocketop/rawtrap.c`, 켜기는 `DDNATV_RAW_TRAP=1` 이나
  게스트의 `/etc/pocketop/rawtrap-on`. 12-20 까지 쓰던 Bun 덫과 다른 곳은 그 파일 머리에 있다.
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

F-37 은 새 판에서 소리 없이 돌아올 수 있다: 번호를 못 읽는 꼴로 바뀌거나, 스텁 자리를 못 찾거나, 자리가 640곳을 넘어 적어 두지
못하면 (뜰 때마다 훑어 0.7초쯤 늦어진다). 훅은 주 실행 파일이 Bun 이고 이 가운데 하나면 게스트의 `/var/log/pocketop-rawsys.log` 에
한 줄 남긴다 (같은 파일의 같은 판에는 한 번, 파일이 64 KiB 를 넘으면 더 적지 않는다). 줄의 꼴:
`<시각> claude size=<바이트> mtime=<초> 고친 자리 325, 번호를 못 읽은 svc 0, 다 고침: …`.

- `tools/hook-build/count-svc.py <실행 파일>` 이 `svc` 자리를 센다. 번호를 못 읽은 svc 나 훅이 맡지 않는 경로 시스템 콜이 있으면 1 로 끝난다.
  자리 고르는 법은 `rawsys.c` 와 같게 두고, 받는 번호는 `rawsys_handles` 에서 읽는다.
  게스트에서: `python3 /path/to/count-svc.py ~/.local/share/claude/versions/<판>` (저장소의 파일 하나만 있으면 된다. 같은 폴더의
  `pocketop/rawsys.c` 에서 받는 번호를 읽으므로 `tools/hook-build` 를 통째로 둔다).
- `DDNATV_RAW_LOG=<절대 경로>` 는 고친 자리 수(`patch <이름> sites=… areas=… cached=… ok=… unknown=…`)와 걸린 호출을 한 줄씩 적는다.
  경로는 훅이 바꾸지 않는다 (호스트 경로). 끄기는 [DEBUGGING](../DEBUGGING.md#직접-시스템-콜-받기-끄기).
- `strace` 에서 걸린 호출은 훅이 다시 부른 rootfs 경로의 호출 한 줄로 보인다.
- 일부러 훅을 비켜 가려는 시험 코드는 svc 앞에 `mov x8, #번호` 를 두지 않는다 (`noinline, noipa` 함수로 번호를 넘긴다, `test/openat2-test.c`).
  Bun 꼴 시험 프로그램에서는 그것도 고쳐지므로 이 길을 쓸 수 없다.

## dlopen 한 Go 라이브러리 (12-21)

Go 런타임이 든 Electron 프로그램이 첫 동기화에서 멈췄다: Go 코드의 임시 파일 `open` 이 `no such file or directory`. 그 Go 코드는
`.node` 애드온(Go 노트가 있는 공유 라이브러리)으로 dlopen 된다. Cortex·DroidDeck 은 Go 이미지를 건너뛰고, gosys 는 exec 하는 Go
실행 파일만 고친다. 그래서 그 라이브러리의 시스템 콜은 아무도 받지 않았다 (rawsys 의 덫 시절에도 같았다).

- Go 의 경로 호출은 거의 다 `internal/runtime/syscall.Syscall6` 한 자리를 지난다: 번호와 인자를 스택에서 읽는 일곱 명령(gosys 의
  `k_go_syscall6`) 뒤의 svc. 그 꼴을 Go 라이브러리에서만 고칠 자리로 친다.
- Go 는 고루틴 스택에서 svc 를 부른다. 남는 것은 800바이트쯤이라 C 처리기(`PATH_MAX` 버퍼들)를 그 위에서 돌리면 넘친다. 그래서 Go
  라이브러리의 스텁은 `ddnatv_rawsys_go_slow` 로 간다: 스레드마다 256 KiB 스택을 처음 쓸 때 mmap 으로 잡고(맨 아래 쪽은 막음),
  그리로 옮겨 처리기를 부르고 돌아온다. 고루틴 스택에는 사이트 스텁의 16바이트와 이 길의 16바이트만 쓴다 (gosys 는 256바이트).
  이미 그 스택 위에서 다시 들어오면(시그널 처리기) 커널에 그대로 보낸다.
- 시험: `rawsys-test` 의 Go 라이브러리 꼴(Go 노트, 같은 일곱 명령, 4 KiB 스택 아래 막은 쪽). 큰 스택으로 옮기지 않으면 막은 쪽에
  닿아 죽는 것까지 봤다. 진짜 Go(go1.27, c-shared) 로는 고루틴 64개가 3만 번씩 만들고 지우는 것을 GC 와 함께 돌렸다.
- 남은 것: Go 런타임 자신의 직접 호출(`runtime.open` 등)은 번호를 `orr x8, xzr, #번호` 로 정해 고치지 않는다 (`/sys`·`/proc` 를 읽는
  것들이다). 그 라이브러리가 띄우는 자식 프로세스의 `execve` 는 받지 않는다: Go 는 vfork 한 자식에서 부르는데 훅의 exec 은 그 안에서
  돌릴 만하지 않다. 처음부터 실린(DT_NEEDED) Go 라이브러리는 고치지 않는다 (Cortex 처럼 뜰 때 실린 것은 주 실행 파일만 본다).
  주 실행 파일인 Go 는 전처럼 gosys 가 맡는다.

## 남은 위험

- dlopen 뒤 처리: 붙잡을 이름은 ld.so 가 아는 이름 그대로 쓴다. 한 번의 dlopen 이 16개보다 많이 올리면 나머지는 다음 dlopen 때 본다.
  고치는 중 다른 스레드가 fork 하면 자식은 잠금을 새로 만든다 (`pthread_atfork`). glibc 의 fork 를 거치지 않는 clone 으로 만든
  자식은 그 처리기가 돌지 않지만, 그런 자식(Bun 의 posix_spawn·vfork)은 곧바로 exec 하고 dlopen 하지 않는다.
- 라이브러리를 내리면 그 스텁 자리(쪽 하나쯤)는 남는다 (Cortex 와 같다).
- 고친 자리에서 `pthread_cancel` 의 강제 되감기는 스텁에 CFI 가 없어 끊긴다. Bun·Rust·Zig 는 쓰지 않는다.
