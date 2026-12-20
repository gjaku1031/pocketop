#!/usr/bin/env python3
"""프로그램(주로 Bun 으로 묶은 Claude Code)이 libc 를 거치지 않고 직접 부르는 시스템 콜 자리를 세고, 훅이 그 경로 호출을
모두 받는지 본다 (pocketop/rawsys.c, F-37).

훅은 svc 앞의 `movz x8/w8, #번호` 로 자리를 고른다 (64 명령까지, b·ret 에서 끊기면 그 블록으로 오는 분기에서 읽는다).
Bun 실행 파일에서는 번호가 레지스터로 오는 `mov x8, xN … svc` 도 고친다 (실행할 때의 x8 로 가른다).
새 판이 번호를 다른 꼴로 정하거나(메모리에서 읽기 등), 훅이 맡지 않는 경로 시스템 콜을 직접 부르면 F-37 이 돌아온다.
훅은 Bun 실행 파일에서 그런 것을 보면 게스트의 /var/log/pocketop-rawsys.log 에 한 줄 남긴다. 그 줄이 보이거나 Claude Code
새 판이 나오면 이것으로 본다. 실행하지 않고 바이트만 읽는다. 자리 고르는 법은 rawsys.c 와 같게 둔다.

쓰기: tools/hook-build/count-svc.py [실행 파일]   (안 주면 ~/.local/share/claude/versions/ 의 가장 새 판)
종료 코드: 0 = 훅이 다 받는다, 1 = 번호를 못 읽은 svc 나 훅이 맡지 않는 경로 시스템 콜이 있다, 2 = 읽지 못함
"""
import mmap
import os
import re
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SOURCE = os.path.join(HERE, "pocketop", "rawsys.c")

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
WINDOW = 64
SVC0 = b"\x01\x00\x00\xd4"


def handled_syscalls():
    """rawsys.c 의 rawsys_handles 목록 (번호 → 이름). 훅과 이 도구가 어긋나지 않게 거기서 읽는다"""
    text = open(SOURCE, encoding="utf-8").read()
    m = re.search(r"static int rawsys_handles\(long nr\) \{(.*?)\n\}", text, re.S)
    if not m:
        sys.exit(f"count-svc: {SOURCE} 에서 rawsys_handles 를 못 찾음")
    out = {int(nr): name for nr, name in re.findall(r"case (\d+):\s*// (\w+)", m.group(1))}
    if not out:
        sys.exit(f"count-svc: {SOURCE} 의 rawsys_handles 에 번호가 없음")
    return out


def is_barrier(insn):
    return ((insn & 0xFC000000) == 0x14000000      # b
            or (insn & 0xFFFFFC1F) == 0xD61F0000   # br
            or (insn & 0xFFFFFC1F) == 0xD65F0000)  # ret


def branch_target(q, insn):
    if (insn & 0xFC000000) == 0x14000000:                                            # b
        imm = insn & 0x3FFFFFF
        return q + 4 * (imm - (1 << 26) if imm & (1 << 25) else imm)
    if (insn & 0xFF000010) == 0x54000000 or (insn & 0x7E000000) == 0x34000000:       # b.cond, cbz/cbnz
        imm = (insn >> 5) & 0x7FFFF
        return q + 4 * (imm - (1 << 19) if imm & (1 << 18) else imm)
    if (insn & 0x7E000000) == 0x36000000:                                            # tbz/tbnz
        imm = (insn >> 5) & 0x3FFF
        return q + 4 * (imm - (1 << 14) if imm & (1 << 13) else imm)
    return None


REG = -2  # 번호가 레지스터에서 온다 (rawsys.c 의 RAWSYS_NR_REG)


def walk(mm, at, start):
    """rawsys_nr_walk: (번호 또는 REG 또는 -1, 블록의 처음 또는 None)"""
    for k in range(1, WINDOW + 1):
        p = at - 4 * k
        if p < start:
            return -1, None
        insn, = struct.unpack_from("<I", mm, p)
        if is_barrier(insn):
            return -1, p + 4
        if insn & 0x1F == 8:
            if insn & 0x7FE0001F == 0x52800008:      # movz w8/x8, #번호
                return (insn >> 5) & 0xFFFF, None
            if insn & 0x7FE0FFFF == 0x2A0003E8:      # mov x8, xN / mov w8, wN
                return REG, None
            return -1, None
    return -1, None


def site_nr(mm, at, start, end):
    """rawsys_is_site 의 번호 읽기 (rawsys_nr_walk + rawsys_nr_from_branches)"""
    nr, block = walk(mm, at, start)
    if nr != -1 or block is None:
        return nr
    found, any_ = -1, False
    for q in range(max(start, block - 65536), min(end, at + 65536), 4):
        insn, = struct.unpack_from("<I", mm, q)
        t = branch_target(q, insn)
        if t is None or t < block or t > at:
            continue
        n, _ = walk(mm, q, start)
        if n == -1 or (any_ and n != found):
            return -1
        found, any_ = n, True
    return found


def newest_claude():
    d = os.path.expanduser("~/.local/share/claude/versions")
    try:
        vs = [n for n in os.listdir(d) if re.fullmatch(r"\d+(\.\d+)*", n) and os.path.isfile(os.path.join(d, n))]
    except OSError:
        vs = []
    if not vs:
        sys.exit(f"count-svc: {d} 에 받아 둔 판이 없음 (실행 파일을 인자로 준다)")
    return os.path.join(d, max(vs, key=lambda n: tuple(int(x) for x in n.split("."))))


def note_has_bun(mm, off, size, owner=b"Bun\0"):
    at = 0
    while at + 16 <= size:
        namesz, descsz = struct.unpack_from("<II", mm, off + at)
        if namesz == len(owner) and mm[off + at + 12:off + at + 12 + len(owner)] == owner:
            return True
        nxt = at + 12 + ((namesz + 3) & ~3) + ((descsz + 3) & ~3)
        if nxt <= at:
            break
        at = nxt
    return False


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else newest_claude()
    handled = handled_syscalls()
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

    code, is_bun, is_go = [], False, False
    for i in range(e_phnum):
        p_type, p_flags, p_offset, p_vaddr, _, p_filesz, _, _ = struct.unpack_from("<IIQQQQQQ", mm, e_phoff + i * e_phentsize)
        if p_type == 1 and p_flags & 1 and not p_flags & 2 and p_filesz:
            code.append((p_offset, p_vaddr, p_filesz))
        elif p_type == 4:
            is_bun = is_bun or note_has_bun(mm, p_offset, p_filesz)
            is_go = is_go or note_has_bun(mm, p_offset, p_filesz, b"Go\0\0")
    go_lib = is_go and e_type == 3  # dlopen 하는 Go 라이브러리: 훅이 Syscall6 자리도 고친다 (Go 실행 파일은 gosys 가 맡는다)
    go_syscall6 = struct.pack("<7I", 0xF94007E8, 0xF9400BE0, 0xF9400FE1, 0xF94013E2, 0xF94017E3, 0xF9401BE4, 0xF9401FE5)
    go6 = 0

    counts, unknown, sites, reg = {}, [], [], 0
    for off, vaddr, size in code:
        start = off + ((-vaddr) & 3)            # 명령 경계 (주소가 4 의 배수인 곳)
        at = mm.find(SVC0, start, off + size)
        while at >= 0:
            if (at - start) % 4 == 0:
                nr = site_nr(mm, at, start, off + size)
                if go_lib and at - start >= 28 and mm[at - 28:at] == go_syscall6:
                    go6 += 1
                    sites.append(vaddr + at - off)
                elif nr == REG and is_bun:
                    reg += 1
                    sites.append(vaddr + at - off)
                elif nr < 0:
                    unknown.append(vaddr + at - off)
                else:
                    counts[nr] = counts.get(nr, 0) + 1
                    if nr in handled:
                        sites.append(vaddr + at - off)
            at = mm.find(SVC0, at + 1, off + size)

    lo = min((v for _, v, _ in code), default=0)
    hi = max((v + s for _, v, s in code), default=0)
    total = sum(counts.values()) + len(unknown) + reg + go6
    print(f"파일: {path}")
    print(f"ELF: {'EXEC (PIE 아님)' if e_type == 2 else 'DYN (PIE)' if e_type == 3 else f'e_type={e_type}'}, "
          f"Bun 노트 {'있음' if is_bun else '없음'}, 실행 세그먼트 {len(code)}개 {lo:#x}-{hi:#x}")
    span = (max(sites) - min(sites)) >> 20 if sites else 0
    print(f"svc #0 자리 {total} (훅이 고칠 자리 {len(sites)}, 그 가운데 번호가 레지스터로 오는 것 {reg}, Go 의 Syscall6 {go6}, "
          f"4 KiB 쪽 {len({a >> 12 for a in sites})}개, 폭 {span} MiB / 번호를 못 읽음 {len(unknown)})")
    print()
    print(f"{'번호':>5}  {'이름':<20} {'자리':>5}  경로?")
    missed = []
    for nr, c in sorted(counts.items(), key=lambda kv: (-kv[1], kv[0])):
        if nr in handled:
            mark = "예, 훅이 받음"
        elif nr in PATH_SYSCALLS:
            mark = "예, 훅이 안 받음 ← F-37"
            missed.append(f"{PATH_SYSCALLS[nr]}({nr}) {c}곳")
        else:
            mark = "아니오"
        print(f"{nr:>5}  {NAMES.get(nr, '?'):<20} {c:>5}  {mark}")
    print()

    bad = []
    if missed:
        bad.append("훅이 맡지 않는(rawsys_handles 에 없는) 경로 시스템 콜을 직접 부른다: " + ", ".join(missed))
    if unknown:
        shown = ", ".join(f"{a:#x}" for a in unknown[:10]) + (" …" if len(unknown) > 10 else "")
        bad.append(f"번호를 못 읽은 svc {len(unknown)}곳({shown}): 경로 시스템 콜이면 훅이 못 받는다"
                   f"{'' if is_bun else ' (Bun 이 아니라 번호가 레지스터로 오는 것도 여기에 센다)'}. "
                   f"objdump -d --start-address=<주소-0x100> --stop-address=<주소+4> 로 x8 을 본다")
    if sites and len(unknown) > len(sites) and not go6:
        bad.append(f"못 읽은 svc({len(unknown)})가 고칠 자리({len(sites)})보다 많다: dlopen 으로 올리는 라이브러리면 훅은 이 파일을 "
                   f"한 명령도 고치지 않는다 (rawsys.c 의 다른 곳 10)")
    if bad:
        for b in bad:
            print("판정: " + b)
        return 1
    print("판정: 직접 부르는 경로 시스템 콜은 모두 훅이 받는다")
    return 0


if __name__ == "__main__":
    sys.exit(main())
