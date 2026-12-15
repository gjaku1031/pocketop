#!/usr/bin/python3
"""깔린 카카오톡의 로고를 꺼내 앱 메뉴·독·작업 표시줄이 쓸 PNG 로 둔다. 로고는 카카오의 것이라 이 확장에 담지 않는다.

  icon.py <KakaoTalk.exe> <나올 PNG>

윈도우 프로그램의 아이콘 자원(RT_GROUP_ICON 의 첫 묶음)에서 가장 큰 그림을 고른다. 큰 것은 보통 PNG 를 그대로 품고,
아니면 BMP 라 PNG 로 바꾼다 (32·24 비트만. 더 낮은 것은 다음 크기로 넘어간다).
Wine 의 winemenubuilder 가 하는 일이지만 그것은 꺼 두었다 (확장 wine 의 pocketop-wine): 메뉴와 바탕화면에 바로가기를 흩뿌린다.
꺼내지 못하면 아무것도 쓰지 않고 1 로 끝난다.
"""
import mmap
import os
import struct
import sys
import tempfile
import zlib

RT_ICON, RT_GROUP_ICON = 3, 14
PNG = b"\x89PNG\r\n\x1a\n"


class Pe:
    def __init__(self, b):
        self.b = b
        if b[:2] != b"MZ":
            raise ValueError("PE 가 아님")
        pe = struct.unpack_from("<I", b, 60)[0]
        if b[pe:pe + 4] != b"PE\0\0":
            raise ValueError("PE 가 아님")
        count, optional = struct.unpack_from("<H", b, pe + 6)[0], struct.unpack_from("<H", b, pe + 20)[0]
        head = pe + 24
        magic = struct.unpack_from("<H", b, head)[0]
        dirs = head + {0x10b: 96, 0x20b: 112}[magic]   # 32비트, 64비트 파일
        self.rsrc = struct.unpack_from("<I", b, dirs + 8 * 2)[0]   # 데이터 디렉터리 2: 자원
        if not self.rsrc:
            raise ValueError("자원 없음")
        table = head + optional
        self.sections = [struct.unpack_from("<IIII", b, table + 40 * i + 8) for i in range(count)]   # 메모리 크기, 메모리 자리, 파일 크기, 파일 자리

    def at(self, rva):
        """메모리 자리 → 파일 자리"""
        for vsize, va, size, raw in self.sections:
            if va <= rva < va + max(vsize, size):
                return raw + rva - va
        raise ValueError("자리가 구역 밖")

    def entries(self, offset):
        """자원 디렉터리의 항목 → [(이름 또는 번호, 아래 디렉터리인가, 자원 안의 자리)]. 이름 있는 것이 앞, 번호는 작은 것부터다"""
        named, ids = struct.unpack_from("<HH", self.b, self.at(self.rsrc) + offset + 12)
        out = []
        for i in range(named + ids):
            name, to = struct.unpack_from("<II", self.b, self.at(self.rsrc) + offset + 16 + 8 * i)
            out.append((None if name & 0x80000000 else name, bool(to & 0x80000000), to & 0x7FFFFFFF))
        return out

    def first(self, offset):
        """아래 디렉터리를 따라 내려가 처음 만나는 자원의 내용 (언어는 가리지 않는다)"""
        for _, below, to in self.entries(offset):
            if below:
                return self.first(to)
            rva, size = struct.unpack_from("<II", self.b, self.at(self.rsrc) + to)
            return bytes(self.b[self.at(rva):self.at(rva) + size])
        raise ValueError("빈 자원")

    def resource(self, kind, name=None):
        for n, below, to in self.entries(0):
            if n == kind and below:
                for m, below2, to2 in self.entries(to):
                    if name is None or m == name:
                        return self.first(to2) if below2 else None
        return None


def pictures(b):
    """첫 아이콘 묶음의 그림들, 큰 것부터 → [(변, 비트, 내용)]. 탐색기도 첫 묶음을 프로그램의 아이콘으로 쓴다"""
    pe = Pe(b)
    group = pe.resource(RT_GROUP_ICON)
    if not group:
        raise ValueError("아이콘 없음")
    _, kind, count = struct.unpack_from("<HHH", group, 0)
    if kind != 1:
        raise ValueError("아이콘 묶음이 아님")
    out = []
    for i in range(count):
        width, height, _, _, _, bits, _, icon = struct.unpack_from("<BBBBHHIH", group, 6 + 14 * i)
        data = pe.resource(RT_ICON, icon)
        if data:
            out.append((max(width or 256, height or 256), bits, data))
    return sorted(out, key=lambda x: (x[0], x[1]), reverse=True)


def png(width, height, rgba):
    """RGBA 줄들 → PNG"""
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    rows = b"".join(b"\0" + rgba[y * width * 4:(y + 1) * width * 4] for y in range(height))
    return PNG + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b"")


def bmp(data):
    """아이콘의 BMP(머리 + 색 + 가림판, 높이는 둘을 합친 것) → PNG. 32·24 비트만"""
    size, width, height, _, bits = struct.unpack_from("<IiiHH", data, 0)
    height //= 2
    if bits not in (32, 24) or width <= 0 or height <= 0:
        raise ValueError("모르는 BMP")
    stride = (width * bits // 8 + 3) // 4 * 4
    mask_stride = (width + 31) // 32 * 4
    colour, mask = size, size + stride * height
    if len(data) < mask + mask_stride * height:
        raise ValueError("BMP 가 잘림")
    rgba = bytearray(width * height * 4)
    for y in range(height):
        row = colour + (height - 1 - y) * stride   # 아래 줄부터 적혀 있다
        for x in range(width):
            p = row + x * bits // 8
            rgba[(y * width + x) * 4:(y * width + x) * 4 + 3] = data[p + 2], data[p + 1], data[p]
            rgba[(y * width + x) * 4 + 3] = data[p + 3] if bits == 32 else 255
    if bits == 24 or not any(rgba[3::4]):   # 투명도가 없는 그림: 가림판(1 이면 투명)을 쓴다
        for y in range(height):
            row = mask + (height - 1 - y) * mask_stride
            for x in range(width):
                rgba[(y * width + x) * 4 + 3] = 0 if data[row + x // 8] >> (7 - x % 8) & 1 else 255
    return png(width, height, bytes(rgba))


def best(b):
    for _, _, data in pictures(b):
        if data[:8] == PNG:
            return data
        try:
            return bmp(data)
        except (ValueError, struct.error):
            continue
    raise ValueError("그릴 수 있는 그림 없음")


def main(exe, out):
    try:
        with open(exe, "rb") as f, mmap.mmap(f.fileno(), 0, access=mmap.ACCESS_READ) as b:
            picture = best(b)
    except (OSError, ValueError, KeyError, IndexError, RecursionError, struct.error) as e:   # 자원 디렉터리가 돌고 돌면 RecursionError
        print("icon.py: %s 에서 아이콘을 꺼내지 못함: %s" % (exe, e), file=sys.stderr)
        return 1
    # 다 쓴 뒤에 바꿔 놓는다: KDE 가 반쯤 쓴 그림을 읽지 않게
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(os.path.abspath(out)), prefix=".icon.")
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(picture)
        os.chmod(tmp, 0o644)
        os.replace(tmp, out)
    except BaseException:
        os.unlink(tmp)
        raise
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print("usage: icon.py <KakaoTalk.exe> <out.png>", file=sys.stderr)
        sys.exit(2)
    sys.exit(main(sys.argv[1], sys.argv[2]))
