#!/usr/bin/env python3
"""우분투 안에서, 서로의 하드 링크로 보이지만 내용이나 크기가 다른 파일의 묶음이 몇인지 센다 (가지 `072` 의 docs/UPSTREAM.md U-28).

폰의 하드 링크는 훅이 사본으로 흉내 내고 표(/var/lib/ddnatv/hardlinks)에 적는다. 0.7.1 까지의 훅은 지운 링크의 칸을 드물게 남겨, 나중에 만든
상관없는 파일이 옛 파일의 링크로 보일 수 있었다. 그런 짝을 tar 나 rsync -H 로 묶으면 한쪽의 내용이 빠진다.

읽기만 한다: 파일을 만들거나 고치지 않고, 파일의 이름과 내용은 찍지 않는다. 찍는 것은 수뿐이다.
내용이 다른 묶음에는 링크를 만든 뒤 한쪽에 쓴 것도 들 수 있다: 묶음의 수는 의심할 것의 위쪽 한계다.

usage: hardlink-check.py [시작 폴더, 없으면 /]      우분투 안에서 (훅을 거친 답을 봐야 한다)
끝 코드: 0 = 다른 묶음이 없다, 1 = 있다, 2 = 볼 수 없었다
"""
import os
import stat
import struct
import sys

TABLE = "/var/lib/ddnatv/hardlinks"
HEAD = 64
SLOT = struct.Struct("=QQqqQQIIII")
SLOTS = 8192
MAGIC = 0x6B6E6C43
CTIME_SET = 0x80000000
SKIP = {"/proc", "/sys", "/dev"}
CHUNK = 1 << 20


def read_table(path):
    """표의 (머리의 수, 쓰는 칸들). 표가 없으면 None"""
    try:
        with open(path, "rb") as f:
            data = f.read(HEAD + SLOT.size * SLOTS)
    except FileNotFoundError:
        return None
    if len(data) < HEAD + SLOT.size * SLOTS:
        raise ValueError("표가 짧다")
    magic, version, _seq, used, _deleted = struct.unpack_from("=5I", data)
    if magic != MAGIC or version != 1:
        raise ValueError("모르는 꼴의 표")
    slots = [s for s in SLOT.iter_unpack(data[HEAD:HEAD + SLOT.size * SLOTS]) if s[6] == 1]
    return used, slots


def walk(top):
    """top 과 같은 파일 시스템의 보통 파일을 하나씩: (경로, 커널이 말하는 번호, 훅이 말하는 lstat). 못 본 폴더의 수는 walk.missed"""
    walk.missed = 0
    device = os.lstat(top).st_dev
    todo = [top]
    while todo:
        folder = todo.pop()
        try:
            entries = list(os.scandir(folder))
        except OSError:
            walk.missed += 1
            continue
        for e in entries:
            try:
                st = os.lstat(e.path)
            except OSError:
                continue
            if stat.S_ISDIR(st.st_mode):
                if st.st_dev == device and e.path not in SKIP:
                    todo.append(e.path)
            elif stat.S_ISREG(st.st_mode) and st.st_dev == device:
                # 폴더에 적힌 번호(d_ino)는 훅이 바꾸지 않는다
                yield e.path, e.inode(), st


def open_quietly(path):
    """읽은 시각도 남기지 않고 연다. 남의 파일이라 거절되면 그냥 연다"""
    flags = os.O_RDONLY | os.O_CLOEXEC | os.O_NOFOLLOW
    try:
        return os.open(path, flags | os.O_NOATIME)
    except PermissionError:
        return os.open(path, flags)


def same_content(a, b):
    """두 파일의 내용이 같은가"""
    with open(open_quietly(a), "rb") as x, open(open_quietly(b), "rb") as y:
        while True:
            p, q = x.read(CHUNK), y.read(CHUNK)
            if p != q:
                return False
            if not p:
                return True


def main(argv):
    top = argv[1] if len(argv) > 1 else "/"
    try:
        table = read_table(TABLE)
    except (OSError, ValueError) as e:
        print(f"표를 읽지 못함: {e}", file=sys.stderr)
        return 2
    if table is None:
        print("표가 없다: 흉내 낸 하드 링크를 만든 적이 없다")
        return 0
    used, slots = table
    recorded = {s[1] for s in slots}

    groups, numbers, files = {}, set(), 0
    for path, number, st in walk(top):
        files += 1
        if number in recorded:
            numbers.add(number)
        if st.st_nlink > 1:
            groups.setdefault((st.st_dev, st.st_ino), []).append((path, st.st_size))

    sizes = contents = unread = pairs = 0
    for members in groups.values():
        if len(members) < 2:
            continue
        pairs += 1
        if len({size for _, size in members}) > 1:
            sizes += 1
            continue
        try:
            if not all(same_content(members[0][0], other) for other, _ in members[1:]):
                contents += 1
        except OSError:
            unread += 1

    print(f"본 파일: {files}")
    print(f"표의 칸: {len(slots)} (머리에 적힌 수 {used}, 한도 6144), ctime 이 적힌 칸: {sum(1 for s in slots if s[9] & CTIME_SET)}")
    if top == "/":
        print(f"표에 있지만 그 번호의 파일이 없는 칸: {sum(1 for s in slots if s[1] not in numbers)}")
    print(f"서로의 링크로 보이는 묶음: {pairs}")
    print(f"그 가운데 크기가 다른 묶음: {sizes}")
    print(f"그 가운데 크기는 같고 내용이 다른 묶음: {contents}")
    if unread or walk.missed:
        print(f"읽지 못한 묶음: {unread}, 열지 못한 폴더: {walk.missed}")
    return 1 if sizes or contents else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
