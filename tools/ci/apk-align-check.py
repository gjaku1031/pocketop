#!/usr/bin/env python3
"""APK 의 lib/ 아래 .so 가 16KB 쪽 기기에서도 올라가는지 본다 (#9).

usage: tools/ci/apk-align-check.py <apk> | --selftest

LOAD 구간의 정렬(p_align)이 모두 16KB 이상이어야 한다. 하나라도 작으면 실패한다.
assets/ 의 것은 앱이 올리는 라이브러리가 아니라(가상 머신의 커널과 initrd) 보지 않는다.
"""
import io
import struct
import sys
import zipfile

PAGE = 0x4000


def load_aligns(data):
    """64비트 리틀 엔디언 ELF 의 LOAD 구간 정렬들"""
    if data[:6] != b"\x7fELF\x02\x01":
        raise ValueError("64비트 ELF 가 아님")
    offset, = struct.unpack_from("<Q", data, 0x20)
    size, count = struct.unpack_from("<HH", data, 0x36)
    headers = [offset + i * size for i in range(count)]
    return [struct.unpack_from("<Q", data, h + 0x30)[0] for h in headers
            if struct.unpack_from("<I", data, h)[0] == 1]


def check(apk):
    """걸린 .so 의 이름들"""
    bad, seen = [], 0
    with zipfile.ZipFile(apk) as z:
        for name in sorted(z.namelist()):
            if not (name.startswith("lib/") and name.endswith(".so")):
                continue
            seen += 1
            data = z.read(name)
            aligns = load_aligns(data)
            ok = bool(aligns) and min(aligns) >= PAGE
            print(f"{'  ' if ok else '✗ '}{name}  {len(data)} 바이트, 정렬 {', '.join(sorted(set(map(hex, aligns))))}")
            if not ok:
                bad.append(name)
    if not seen:
        raise SystemExit("apk-align-check: lib/ 에 .so 가 없음")
    return bad


def selftest():
    def apk(*aligns):
        elf = bytearray(0x40 + 0x38 * len(aligns))
        elf[:6] = b"\x7fELF\x02\x01"
        struct.pack_into("<Q", elf, 0x20, 0x40)
        struct.pack_into("<HH", elf, 0x36, 0x38, len(aligns))
        for i, align in enumerate(aligns):
            struct.pack_into("<I", elf, 0x40 + 0x38 * i, 1)
            struct.pack_into("<Q", elf, 0x40 + 0x38 * i + 0x30, align)
        out = io.BytesIO()
        with zipfile.ZipFile(out, "w") as z:
            z.writestr("lib/arm64-v8a/liba.so", bytes(elf))
            z.writestr("assets/b.so", b"not elf")
        return out
    assert check(apk(0x4000, 0x10000)) == []
    assert check(apk(0x4000, 0x1000)) == ["lib/arm64-v8a/liba.so"]
    print("apk-align-check.py selftest 통과")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    if sys.argv[1] == "--selftest":
        selftest()
    elif wrong := check(sys.argv[1]):
        sys.exit(f"::error::16KB 정렬이 아닌 .so: {', '.join(wrong)}")
