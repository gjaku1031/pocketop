#!/usr/bin/python3
"""Hangover 의 tar 에서 deb 을 꺼내 깔기 전에 줄인다. 그대로 깔면 2.3 GB 이고, 1.5 GB 는 개발자만 쓰는 디버그 정보다.

  slim.py <hangover.tar> <나올 폴더>

빼는 것: 윈도우 쪽 파일(PE)의 디버그 구역, 개발 파일(/usr/include, *.a). 코드는 고치지 않는다.
깔고 나서 지우면 패키지의 파일을 바꾼 것이 되고 빈자리도 3 GB 가 든다. 그래서 deb 을 다시 묶고 판 이름 끝에 +pocketop1 을 붙인다.
GNU tar 는 쓰지 않는다: 게스트에서 큰 압축을 풀다 멈춘 적이 있다 (docs/FINDINGS.md F-11).
"""
import hashlib
import io
import os
import re
import struct
import subprocess
import sys
import tarfile

TAIL = "+pocketop1"


def slim_pe(b):
    """PE 파일의 끝에 붙은 디버그 구역과 심볼 표를 뺀다. 아는 모양이 아니면 그대로 돌려준다"""
    if b[:2] != b"MZ" or len(b) < 64:
        return b
    pe = struct.unpack_from("<I", b, 60)[0]
    if b[pe:pe + 4] != b"PE\0\0":
        return b   # 16비트 파일 (글꼴 등)
    count, _, symbols, nsymbols, optional = struct.unpack_from("<HIIIH", b, pe + 6)
    names = symbols + nsymbols * 18
    table = pe + 24 + optional
    sections = []
    for i in range(count):
        at = table + 40 * i
        name = b[at:at + 8].rstrip(b"\0")
        if re.fullmatch(rb"/\d+", name):   # 8 글자가 넘는 이름은 심볼 표 뒤의 글에 있다
            start = names + int(name[1:])
            name = b[start:b.index(b"\0", start)]
        sections.append((name, *struct.unpack_from("<IIII", b, at + 8)))   # 이름, 메모리 크기, 메모리 자리, 파일 크기, 파일 자리
    debug = [s[0].startswith(b".debug") for s in sections]
    keep = debug.index(True) if True in debug else count
    if keep in (0, count) or not all(debug[keep:]):
        return b
    end = max(raw + size for _, _, _, size, raw in sections[:keep])
    if end > min(raw for _, _, _, size, raw in sections[keep:] if size):
        return b
    out = bytearray(b[:end])
    struct.pack_into("<H", out, pe + 6, keep)
    struct.pack_into("<II", out, pe + 12, 0, 0)
    for i, (name, *_) in enumerate(sections[:keep]):
        out[table + 40 * i:table + 40 * i + 8] = name[:8].ljust(8, b"\0")
    out[table + 40 * keep:table + 40 * count] = bytes(40 * (count - keep))
    align = struct.unpack_from("<I", out, pe + 24 + 32)[0]
    last = sections[keep - 1]
    struct.pack_into("<I", out, pe + 24 + 56, (last[2] + max(last[1], last[3]) + align - 1) // align * align)
    struct.pack_into("<I", out, pe + 24 + 64, 0)   # 검사합: 0 은 '계산하지 않음'
    return bytes(out)


def ar(path, parts):
    """deb 의 겉봉"""
    with open(path, "wb") as f:
        f.write(b"!<arch>\n")
        for name, size, source in parts:
            f.write(b"%-16s%-12d%-6d%-6d%-8s%-10d`\n" % (name.encode(), 0, 0, 0, b"100644", size))
            while chunk := source.read(1 << 20):
                f.write(chunk)
            f.write(b"\n" * (size % 2))


def slim_deb(src, out):
    data, sums, total = out + ".data", [], 0
    with subprocess.Popen(["dpkg-deb", "--fsys-tarfile", src], stdout=subprocess.PIPE) as p:
        with tarfile.open(fileobj=p.stdout, mode="r|") as old, tarfile.open(data, "w:zst", level=3, format=tarfile.GNU_FORMAT) as new:
            for m in old:
                if m.name.startswith("./usr/include") or (m.name.startswith("./usr/lib/wine/") and m.name.endswith(".a")):
                    continue
                if not m.isfile():
                    new.addfile(m)
                    continue
                body = old.extractfile(m).read()
                if re.match(r"\./usr/lib/wine/[^/]+-windows/", m.name):
                    body = slim_pe(body)
                m.size = len(body)
                total += m.size
                sums.append("%s  %s\n" % (hashlib.md5(body).hexdigest(), m.name[2:]))
                new.addfile(m, io.BytesIO(body))
    if p.returncode:
        raise SystemExit("slim.py: %s: dpkg-deb %d" % (os.path.basename(src), p.returncode))
    control = io.BytesIO()
    raw = subprocess.run(["dpkg-deb", "--ctrl-tarfile", src], stdout=subprocess.PIPE, check=True).stdout
    with tarfile.open(fileobj=io.BytesIO(raw)) as old, tarfile.open(fileobj=control, mode="w:gz", format=tarfile.GNU_FORMAT) as new:
        for m in old:
            body = old.extractfile(m).read() if m.isfile() else None
            if m.name == "./control":
                body = re.sub(rb"(?m)^Version: (.*)$", lambda v: b"Version: " + v[1] + TAIL.encode(), body)
                body = re.sub(rb"(?m)^Installed-Size: .*$", b"Installed-Size: %d" % (total >> 10), body)
            elif m.name == "./md5sums":
                body = "".join(sums).encode()
            if body is None:
                new.addfile(m)
            else:
                m.size = len(body)
                new.addfile(m, io.BytesIO(body))
    control = control.getvalue()
    with open(data, "rb") as f:
        ar(out, [("debian-binary", 4, io.BytesIO(b"2.0\n")), ("control.tar.gz", len(control), io.BytesIO(control)),
                 ("data.tar.zst", os.path.getsize(data), f)])
    os.unlink(data)


def main(src, folder):
    with tarfile.open(src) as t:
        for m in t:
            name = os.path.basename(m.name)
            if not m.isfile() or not name.endswith(".deb"):
                continue
            deb = os.path.join(folder, name + ".orig")
            with open(deb, "wb") as f:
                part = t.extractfile(m)
                while chunk := part.read(1 << 20):
                    f.write(chunk)
            slim_deb(deb, os.path.join(folder, name))
            os.unlink(deb)
            print(name, "%d KB → %d KB" % (m.size >> 10, os.path.getsize(os.path.join(folder, name)) >> 10), flush=True)
    os.unlink(src)   # 깔 자리를 비운다


if __name__ == "__main__":
    main(*sys.argv[1:])
