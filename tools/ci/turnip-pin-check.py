#!/usr/bin/python3
"""DD-Turnip 고정값 검사 (#455): GuestManifest.TURNIP 이 가리키는 zip 을 받아 폰이 쓸 수 있는지 본다.

폰은 2단계에서 이 zip 을 받아 sha256·크기가 고정값과 같을 때만 쓰고, 그 안의 linux/libvulkan_freedreno.so 만 꺼낸다
(TurnipUpdate.install, ADR-0006). 판을 올리며 값을 잘못 옮기거나 상류가 zip 구조를 바꾸면 폰에서 2단계를 돌릴 때에야
드러난다 — 여기서 CI 가 먼저 받는다.
보는 것: 크기·sha256 이 고정값과 같다 · linux/libvulkan_freedreno.so 가 있다 · linux/meta.json 의 driverVersion 이
고정값 이름과 같다 · manifest.json 의 drivers.linux.sha256 이 꺼낸 드라이버와 같다.
받기 자체가 안 되면(네트워크·GitLab 잠깐 끊김) ::warning:: 만 찍고 0 — 바깥 사정으로 main·publish 가 막히지 않게.
받은 것이 고정값과 다를 때만 1. sha256 이 다르면 그 뒤(zip 안)는 보지 않는다: 다른 파일의 내용은 뜻이 없다.

usage: tools/ci/turnip-pin-check.py [--zip 받아 둔 zip] [저장소 폴더 (기본 이 저장소)]   틀리면 1
       tools/ci/turnip-pin-check.py --selftest                                     가짜 zip 으로 맞음·틀림을 가르는지 (임시 폴더)
"""
import contextlib
import hashlib
import io
import json
import os
import re
import sys
import tempfile
import urllib.error
import urllib.request
import zipfile

MANIFEST = "android/app/src/hook/java/io/github/gjaku1031/pocketop/guest/GuestManifest.java"
PIN = re.compile(r'TURNIP\s*=\s*new\s+Pin\(\s*"([^"]+)",\s*from\("([^"]+)",\s*DRIVERS,\s*MIRROR\),\s*"([0-9a-f]{64})",\s*(\d+)L\s*\)')
PLACE = re.compile(r'String DRIVERS = "([^"]+/)";')
LIB = "linux/libvulkan_freedreno.so"


def pin(root):
    with open(os.path.join(root, MANIFEST), encoding="utf-8") as f:
        src = f.read()
    m, place = PIN.search(src), PLACE.search(src)
    if not m or not place:
        raise SystemExit(f"turnip-pin-check: {MANIFEST} 에서 TURNIP 고정값 줄을 못 찾음 (줄 모양이 바뀌었나)")
    return m.group(1), place.group(1) + m.group(2), m.group(3), int(m.group(4))


def fetch(url, size, to):
    """size 보다 한 바이트까지만 더 받는다 (주소가 엉뚱한 큰 파일이어도 멈추게)"""
    with urllib.request.urlopen(url, timeout=60) as r, open(to, "wb") as out:
        left = size + 1
        while left > 0:
            b = r.read(min(1 << 16, left))
            if not b:
                break
            out.write(b)
            left -= len(b)


def check(root, zip_path=None):
    name, url, sha, size = pin(root)
    errors = []
    with tempfile.TemporaryDirectory() as t:
        if zip_path is None:
            zip_path = os.path.join(t, "turnip.zip")
            try:
                fetch(url, size, zip_path)
            except (urllib.error.URLError, OSError) as e:   # HTTPError·시간 초과(socket.timeout)도 여기
                print(f"::warning::DD-Turnip 고정값 검사: zip 을 받지 못해 건너뜀 ({url}: {e})")
                return 0
        got = os.path.getsize(zip_path)
        if got != size:
            errors.append(f"크기가 다름: 고정값 {size}, 받은 것 {got}")
        h = hashlib.sha256()
        with open(zip_path, "rb") as f:
            for b in iter(lambda: f.read(1 << 16), b""):
                h.update(b)
        z = None
        if h.hexdigest() != sha:
            errors.append(f"sha256 이 다름: 고정값 {sha}, 받은 것 {h.hexdigest()} (zip 안은 보지 않음)")
        else:
            try:
                z = zipfile.ZipFile(zip_path)
            except zipfile.BadZipFile:
                errors.append("zip 이 아님")
        if z is not None:
            with z:
                names = set(z.namelist())
                if LIB not in names:
                    errors.append(f"zip 안에 {LIB} 가 없음 (TurnipUpdate.install 이 찾는 경로)")
                else:
                    lib_sha = hashlib.sha256(z.read(LIB)).hexdigest()
                    try:
                        drivers = json.loads(z.read("manifest.json"))["drivers"]["linux"]
                        if drivers.get("sha256") != lib_sha:
                            errors.append(f"manifest.json 의 drivers.linux.sha256 ({drivers.get('sha256')}) 이 {LIB} ({lib_sha}) 와 다름")
                    except (KeyError, ValueError, TypeError):
                        errors.append("manifest.json 의 drivers.linux 를 못 읽음")
                try:
                    version = json.loads(z.read("linux/meta.json")).get("driverVersion")
                    if version != name:
                        errors.append(f"linux/meta.json 의 driverVersion ({version}) 이 고정값 이름 ({name}) 과 다름")
                except (KeyError, ValueError, AttributeError):
                    errors.append("linux/meta.json 을 못 읽음 (설치가 라이선스 폴더에 넣어 깔린 판을 알리는 파일)")
    if errors:
        print(f"DD-Turnip 고정값 검사 실패 ({name}, {MANIFEST}):")
        for e in errors:
            print("  " + e)
        return 1
    print(f"DD-Turnip 고정값 검사 통과: {name} ({size} 바이트, sha256 {sha[:16]}…, {LIB} 있음)")
    return 0


def selftest():
    with tempfile.TemporaryDirectory() as t:
        def make(path, with_lib=True, version="DD-Turnip-v9.9.9", lib=b"\x7fELF glibc"):
            with zipfile.ZipFile(path, "w") as z:
                z.writestr("NOTICE", "n")
                z.writestr("linux/meta.json", json.dumps({"driverVersion": version}))
                z.writestr("manifest.json", json.dumps({"drivers": {"linux": {"sha256": hashlib.sha256(b"\x7fELF glibc").hexdigest()}}}))
                if with_lib:
                    z.writestr(LIB, lib)
            with open(path, "rb") as f:
                data = f.read()
            return hashlib.sha256(data).hexdigest(), len(data)

        def repo(sha, size):
            os.makedirs(os.path.join(t, os.path.dirname(MANIFEST)), exist_ok=True)
            with open(os.path.join(t, MANIFEST), "w", encoding="utf-8") as f:
                f.write('    private static final String DRIVERS = "https://example.invalid/";\n'
                        '    public static final Pin TURNIP = new Pin("DD-Turnip-v9.9.9", from("DD-Turnip-v9.9.9.zip", DRIVERS, MIRROR),\n'
                        f'            "{sha}", {size}L);\n')

        def run(zip_path):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                code = check(t, zip_path)
            return code, out.getvalue()

        good = os.path.join(t, "good.zip")
        sha, size = make(good)
        repo(sha, size)
        code, out = run(good)
        assert code == 0, "맞는 zip 이 실패함:\n" + out
        repo(sha, size + 1)
        code, out = run(good)
        assert code == 1 and "크기가 다름" in out, "크기 다름을 못 잡음:\n" + out
        nolib = os.path.join(t, "nolib.zip")
        make(nolib, with_lib=False)
        repo(sha, size)
        code, out = run(nolib)
        assert code == 1 and "sha256 이 다름" in out and LIB not in out, "sha256 이 달라도 zip 안을 봄:\n" + out
        repo(sha, size)
        with open(os.path.join(t, MANIFEST), encoding="utf-8") as f:
            src = f.read()
        with open(os.path.join(t, MANIFEST), "w", encoding="utf-8") as f:
            f.write(src.replace("https://example.invalid/", "file://" + os.path.join(t, "없음") + "/"))
        code, out = run(None)
        assert code == 0 and out.startswith("::warning::"), "받기 실패를 경고로 넘기지 않음:\n" + out
        for kind, args, want in (("드라이버 없음", {"with_lib": False}, LIB + " 가 없음"),
                                 ("판 다름", {"version": "DD-Turnip-v1.0.0"}, "driverVersion"),
                                 ("드라이버 해시 다름", {"lib": b"other"}, "drivers.linux.sha256")):
            bad = os.path.join(t, f"bad-{len(kind)}.zip")
            repo(*make(bad, **args))
            code, out = run(bad)
            assert code == 1 and want in out, f"{kind} 을 못 잡음:\n" + out
    print("turnip-pin-check 자체 시험 통과")
    return 0


def main(argv):
    if argv == ["--selftest"]:
        return selftest()
    zip_path = None
    if argv[:1] == ["--zip"]:
        zip_path, argv = argv[1], argv[2:]
    root = argv[0] if argv else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
    return check(root, zip_path)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
