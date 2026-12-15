#!/usr/bin/env python3
"""Bun 으로 묶은 실행 파일(Claude Code 등)이 libc 를 거치지 않고 직접 부르는 시스템 콜 자리를 센다 (#308, F-37).

훅의 덫(patches/pocketop-308-bun-rawtrap.patch 의 g_rawtrap_syscalls)은 잡는 번호 목록이 고정이다. 새 판이 그 밖의
경로 시스템 콜(statx·readlinkat …)을 직접 부르거나, PIE 로 바뀌거나, Bun 노트가 빠지면 F-37 이 소리 없이 돌아온다.
Claude Code 새 판이 나오면 이것으로 본다. 실행하지 않고 바이트만 읽는다.

세는 법: 실행 세그먼트(PT_LOAD + PF_X)의 `svc #0` 마다 앞 16 명령 안의 `movz x8/w8, #번호` 로 번호를 읽는다.
창은 상류 hook/static_programs.c 의 a64_patch_seccomp_syscalls 와 같다 (x8 을 쓰거나 분기하면 멈춘다).

쓰기: tools/hook-build/count-svc.py [실행 파일]   (안 주면 ~/.local/share/claude/versions/ 의 가장 새 판)
종료 코드: 0 = 덫이 다 잡는다, 1 = 덫이 못 잡는 경로 시스템 콜이 있거나 덫이 걸리지 않는 꼴이다, 2 = 읽지 못함
"""
import mmap
import os
import re
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PATCH = os.path.join(HERE, "patches", "pocketop-308-bun-rawtrap.patch")

# AArch64(asm-generic) 시스템 콜 가운데 경로를 받는 것
PATH_SYSCALLS = {
    5: "setxattr", 6: "lsetxattr", 8: "getxattr", 9: "lgetxattr", 11: "listxattr", 12: "llistxattr",
    14: "removexattr", 15: "lremovexattr", 27: "inotify_add_watch", 33: "mknodat", 34: "mkdirat",
    35: "unlinkat", 36: "symlinkat", 37: "linkat", 38: "renameat", 39: "umount2", 40: "mount",
    41: "pivot_root", 43: "statfs", 45: "truncate", 48: "faccessat", 49: "chdir", 51: "chroot",
    53: "fchmodat", 54: "fchownat", 56: "openat", 78: "readlinkat", 79: "newfstatat", 88: "utimensat",
    89: "acct", 221: "execve", 224: "swapon", 225: "swapoff", 262: "fanotify_mark",
    264: "name_to_handle_at", 276: "renameat2", 281: "execveat", 291: "statx", 428: "open_tree",
    429: "move_mount", 433: "fspick", 437: "openat2", 439: "faccessat2", 452: "fchmodat2",
    463: "setxattrat", 464: "getxattrat", 465: "listxattrat", 466: "removexattrat", 467: "open_tree_attr",
    468: "file_getattr", 469: "file_setattr",
}
# 이름만 보이려는 것 (경로 아님)
OTHER_SYSCALLS = {
    17: "getcwd", 23: "dup", 24: "dup3", 25: "fcntl", 29: "ioctl", 57: "close", 61: "getdents64",
    62: "lseek", 63: "read", 64: "write", 65: "readv", 66: "writev", 67: "pread64", 68: "pwrite64",
    80: "fstat", 93: "exit", 94: "exit_group", 98: "futex", 129: "kill", 131: "tgkill", 134: "rt_sigaction",
    135: "rt_sigprocmask", 172: "getpid", 178: "gettid", 220: "clone", 222: "mmap", 215: "munmap",
    226: "mprotect", 233: "madvise", 260: "wait4", 278: "getrandom", 279: "memfd_create", 293: "rseq",
    434: "pidfd_open", 435: "clone3", 441: "epoll_pwait2",
}
NAMES = {**OTHER_SYSCALLS, **PATH_SYSCALLS}
WINDOW = 16
SVC0 = b"\x01\x00\x00\xd4"


def trapped_syscalls():
    """패치의 g_rawtrap_syscalls 목록 (번호 → 이름). 훅과 이 도구가 어긋나지 않게 거기서 읽는다"""
    text = open(PATCH, encoding="utf-8").read()
    m = re.search(r"g_rawtrap_syscalls\[\]\s*=\s*\{([^}]*)\}", text)
    if not m:
        sys.exit(f"count-svc: {PATCH} 에서 g_rawtrap_syscalls 를 못 찾음")
    by_name = {v: k for k, v in NAMES.items()}
    out = {}
    for name in re.findall(r"__NR_(\w+)", m.group(1)):
        if name not in by_name:
            print(f"count-svc: 덫 목록의 __NR_{name} 번호를 이 도구가 모름 (PATH_SYSCALLS 에 넣는다)", file=sys.stderr)
            sys.exit(2)
        out[by_name[name]] = name
    return out


def ends_window(insn):
    if insn & 0x1F == 8:                       # x8/w8 에 쓰는 명령 (어림)
        return True
    return ((insn & 0xFFE0001F) == 0xD4000001  # svc #imm
            or (insn & 0x7C000000) == 0x14000000  # b, bl
            or (insn & 0xFF000010) == 0x54000000  # b.cond
            or (insn & 0x7E000000) == 0x34000000  # cbz, cbnz
            or (insn & 0x7E000000) == 0x36000000  # tbz, tbnz
            or (insn & 0xFE000000) == 0xD6000000)  # br, blr, ret


def newest_claude():
    d = os.path.expanduser("~/.local/share/claude/versions")
    try:
        vs = [n for n in os.listdir(d) if re.fullmatch(r"\d+(\.\d+)*", n) and os.path.isfile(os.path.join(d, n))]
    except OSError:
        vs = []
    if not vs:
        sys.exit(f"count-svc: {d} 에 받아 둔 판이 없음 (실행 파일을 인자로 준다)")
    return os.path.join(d, max(vs, key=lambda n: tuple(int(x) for x in n.split("."))))


def note_has_bun(mm, off, size):
    at = 0
    while at + 16 <= size:
        namesz, descsz = struct.unpack_from("<II", mm, off + at)
        if namesz == 4 and mm[off + at + 12:off + at + 16] == b"Bun\0":
            return True
        nxt = at + 12 + ((namesz + 3) & ~3) + ((descsz + 3) & ~3)
        if nxt <= at:
            break
        at = nxt
    return False


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else newest_claude()
    trapped = trapped_syscalls()
    try:
        f = open(path, "rb")
        mm = mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ)
    except (OSError, ValueError) as e:
        sys.exit(f"count-svc: {path} 를 읽지 못함: {e}")
    if mm[:4] != b"\x7fELF" or mm[4] != 2 or mm[5] != 1:
        print(f"count-svc: {path} 는 64비트 리틀 엔디언 ELF 가 아님", file=sys.stderr)
        return 2
    e_type, e_machine = struct.unpack_from("<HH", mm, 16)
    e_phoff, = struct.unpack_from("<Q", mm, 32)
    e_phentsize, e_phnum = struct.unpack_from("<HH", mm, 54)
    if e_machine != 183:
        print(f"count-svc: AArch64 실행 파일이 아님 (e_machine={e_machine})", file=sys.stderr)
        return 2

    code, is_bun = [], False
    for i in range(e_phnum):
        p_type, p_flags, p_offset, p_vaddr, _, p_filesz, _, _ = struct.unpack_from("<IIQQQQQQ", mm, e_phoff + i * e_phentsize)
        if p_type == 1 and p_flags & 1 and p_filesz:
            code.append((p_offset, p_vaddr, p_filesz))
        elif p_type == 4 and note_has_bun(mm, p_offset, p_filesz):
            is_bun = True

    counts, unknown, path_pages = {}, [], set()
    for off, vaddr, size in code:
        start = off + ((-vaddr) & 3)            # 명령 경계 (주소가 4 의 배수인 곳)
        at = mm.find(SVC0, start, off + size)
        while at >= 0:
            if (at - start) % 4 == 0:
                nr = None
                for j in range(1, WINDOW + 1):
                    p = at - 4 * j
                    if p < off:
                        break
                    insn, = struct.unpack_from("<I", mm, p)
                    if insn & 0x7FE0001F == 0x52800008:   # movz x8/w8, #nr (hw=0)
                        nr = (insn >> 5) & 0xFFFF
                        break
                    if ends_window(insn):
                        break
                if nr is None:
                    unknown.append(vaddr + at - off)
                else:
                    counts[nr] = counts.get(nr, 0) + 1
                    if nr in PATH_SYSCALLS:
                        path_pages.add((vaddr + at - off) >> 12)
            at = mm.find(SVC0, at + 1, off + size)

    lo = min((v for _, v, _ in code), default=0)
    hi = max((v + s for _, v, s in code), default=0)
    total = sum(counts.values()) + len(unknown)
    n_path = sum(c for nr, c in counts.items() if nr in PATH_SYSCALLS)
    print(f"파일: {path}")
    print(f"ELF: {'EXEC (PIE 아님)' if e_type == 2 else 'DYN (PIE)' if e_type == 3 else f'e_type={e_type}'}, "
          f"Bun 노트 {'있음' if is_bun else '없음'}, 실행 세그먼트 {len(code)}개 {lo:#x}-{hi:#x}")
    print(f"svc #0 자리 {total} (경로 {n_path}, 4 KiB 쪽 {len(path_pages)}개 / 번호를 못 읽음 {len(unknown)})")
    print(f"덫이 잡는 번호 (패치): {', '.join(f'{n}({nr})' for nr, n in sorted(trapped.items()))}")
    print()
    print(f"{'번호':>5}  {'이름':<20} {'자리':>5}  경로?")
    missed = []
    for nr, c in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0])):
        if nr in PATH_SYSCALLS:
            mark = "예, 덫이 잡음" if nr in trapped else "예, 덫이 못 잡음 ← F-37"
            if nr not in trapped:
                missed.append(f"{PATH_SYSCALLS[nr]}({nr}) {c}곳")
        else:
            mark = "아니오"
        print(f"{nr:>5}  {NAMES.get(nr, '?'):<20} {c:>5}  {mark}")
    print()

    bad = []
    if e_type != 2:
        bad.append("PIE 다: 훅은 PIE 가 아닌 실행 파일에만 덫을 단다 (rawtrap.c)")
    if not is_bun:
        bad.append("Bun 노트가 없다: 훅이 덫을 달지 않는다")
    if missed:
        bad.append("덫 목록(g_rawtrap_syscalls)에 없는 경로 시스템 콜을 직접 부른다: " + ", ".join(missed))
    if unknown:
        # 사이에 분기가 끼면 창이 멈춘다 (2.1.337 의 두 곳은 tbnz 를 사이에 둔 newfstatat). 덫은 번호로 거르니 그 자리도 번호대로 걸린다
        shown = ", ".join(f"{a:#x}" for a in unknown[:10]) + (" …" if len(unknown) > 10 else "")
        print(f"참고: 번호를 못 읽은 svc {len(unknown)}곳({shown})은 경로 시스템 콜일 수도 있다. "
              f"objdump -d --start-address=<주소-0x40> --stop-address=<주소+4> 로 x8 을 본다")
    if bad:
        for b in bad:
            print("판정: " + b)
        return 1
    print("판정: 직접 부르는 경로 시스템 콜은 모두 덫이 잡는다")
    return 0


if __name__ == "__main__":
    sys.exit(main())
