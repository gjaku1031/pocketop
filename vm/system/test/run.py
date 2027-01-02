#!/usr/bin/env python3
"""빈 디스크에서 데스크탑까지. vm/system/test.sh 가 도커 안에서 부른다. 단계와 쓰는 법은 거기에 있다."""
import gzip
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import threading
import time

import marker9p
import mirror
from machine import MB, VM, Machine

WORK = f"{VM}/build/test-system"
DONE = f"{WORK}/done"           # full 이 다 깐 디스크. desktop 이 쓴다
SYSTEM_GB, HOME_GB = 32, 64     # docs/avf/DESIGN.md "디스크"
results = []


class Stop(Exception):
    """이 단계는 더 할 것이 없다. 까닭은 앞의 FAIL 에 있다"""


net = None


def check(name, ok, detail=""):
    results.append(bool(ok))
    print(f"{'PASS' if ok else 'FAIL'} {name}{' | ' + str(detail) if detail != '' else ''}", flush=True)
    return ok


def info(name, detail):
    print(f"INFO {name} | {detail}", flush=True)


# ---- 디스크와 initrd ----

def blank(name, gb, new=True):
    """앱이 만드는 꼴의 디스크: 드문 파일이고 마지막 4KB 에 새것이라는 글이 있다"""
    path = f"{WORK}/{name}"
    if os.path.exists(path):
        os.unlink(path)
    with open(path, "wb") as f:
        f.truncate(gb << 30)
    if new:
        mark_new(path)
    return path


def mark_new(path, size=None):
    """앱이 새 디스크에 적는 글. size 는 틀린 크기를 적어 볼 때"""
    end = os.path.getsize(path)
    write_at(path, end - 4096, f"pocketop: new disk {size or end}".encode())


def is_new(path):
    with open(path, "rb") as f:
        f.seek(-4096, os.SEEK_END)
        return f.read().strip(b"\0") == f"pocketop: new disk {os.path.getsize(path)}".encode()


def disks(name, system=SYSTEM_GB, home=HOME_GB):
    return [blank(f"{name}-system.img", system), blank(f"{name}-home.img", home)]


def stored_mb(path):
    return os.stat(path).st_blocks * 512 // MB


def digest(path):
    """0 이 아닌 64KB 블록마다의 해시. 드문 파일의 든 곳만 읽는다. 어디까지 든 곳으로 치는지는 파일 시스템이 바꾸므로 세지 않는다"""
    out, size, at, block = {}, os.path.getsize(path), 0, 65536
    with open(path, "rb") as f:
        while at < size:
            try:
                at = os.lseek(f.fileno(), at, os.SEEK_DATA) // block * block
            except OSError:
                break
            end = os.lseek(f.fileno(), at, os.SEEK_HOLE) if os.lseek(f.fileno(), at, os.SEEK_DATA) == at else at + 1
            f.seek(at)
            while at < end:
                piece = f.read(block)
                if piece.strip(b"\0"):
                    out[at] = hashlib.sha256(piece).hexdigest()
                at += block
    return out


def make_fs(path, label, files):
    """files: 이름 → 글이나 바이트"""
    root = f"{WORK}/root"
    shutil.rmtree(root, ignore_errors=True)
    for name, text in files.items():
        os.makedirs(os.path.dirname(f"{root}/{name}"), exist_ok=True)
        with open(f"{root}/{name}", "wb") as f:
            f.write(text if isinstance(text, bytes) else text.encode())
    subprocess.run(["mke2fs", "-q", "-F", "-t", "ext4", "-b", "4096", "-L", label, "-d", root, path], check=True)


def fs_id(path):
    """파일 시스템의 UUID. 다시 포맷하면 바뀐다"""
    return subprocess.run(["dumpe2fs", "-h", path], capture_output=True, text=True).stdout.split("Filesystem UUID:")[1].split()[0]


def read_file(path, name):
    return subprocess.run(["debugfs", "-R", f"cat {name}", path], capture_output=True, text=True).stdout


def write_at(path, at, data):
    with open(path, "r+b") as f:
        f.seek(at)
        f.write(data)


def with_source(more="", guarded=True, **change):
    """SOURCE 의 값만 바꾸고 more 를 덧붙인 initrd: 뒤에 이어 붙인 것이 앞의 파일을 덮는다. init 은 이 파일을 셸로 읽는다"""
    root, out = f"{WORK}/overlay", f"{WORK}/initrd-changed"
    shutil.rmtree(root, ignore_errors=True)
    os.makedirs(f"{root}/etc/pocketop")
    text = open(f"{VM}/system/SOURCE").read()
    for k, v in change.items():
        text = re.sub(f"(?m)^{k}=.*$", f"{k}={v}", text)
    if "force9p" in more:
        os.makedirs(f"{root}/bin")
        subprocess.run(["musl-gcc", "-static", "-O2", "-Wall", "-Wextra", "-Werror", "-idirafter", "/usr/include", "-idirafter",
                        "/usr/include/aarch64-linux-gnu", "-o", f"{root}/bin/force9p", f"{VM}/system/test/force9p.c"], check=True)
    with open(f"{root}/etc/pocketop/source", "w") as f:
        f.write(text + "\n" + more + "\n")
    if not guarded:  # 대조: 남의 마운트를 보지 않는 init
        init = open(f"{VM}/system/init").read().replace("wipe() { nothing_mounted_in \"$1\"; ", "wipe() { ")
        with open(f"{root}/init", "w") as f:
            f.write(init)
        os.chmod(f"{root}/init", 0o755)
    cpio = subprocess.run("find . | cpio -o -H newc --quiet --owner=0:0", shell=True, cwd=root, check=True, capture_output=True).stdout
    with open(out, "wb") as f:
        f.write(open(f"{VM}/system/out/initrd", "rb").read() + gzip.compress(cpio))
    return out


def boot(name, drives, **kw):
    kw.setdefault("kernel_args", "pocketop.lang=ko_KR.UTF-8 pocketop.tz=Asia/Seoul")
    return Machine(WORK, name, drives, **kw)


def of(event, **want):
    return lambda e: e["event"] == event and all(e.get(k) == v for k, v in want.items())


def settled(e):
    """디스크를 다 살펴 다음 걸음으로 갔거나, 못 간다고 말했다"""
    return e["event"] == "install" or e["event"] == "boot" and e["state"] in ("ok", "failed")


# ---- 단계 ----

def look(name, drives, **kw):
    """켜서 디스크를 다 살필 때까지. (마지막 사건, 포맷한 장치들, 콘솔)"""
    vm = boot(name, drives, clock=False, **kw)
    e = vm.wait(settled, 240) or {}
    time.sleep(1)
    text = vm.text()
    vm.cut()
    return e, re.findall(r"formatting (/dev/vd.)", text), text


def stage_disks():
    """포맷하는 것은 앱이 새것이라고 적은 디스크뿐이다. 시계를 주지 않아 모두 우분투를 받기 전에 멈춘다"""
    d = disks("blank")
    e, made, text = look("blank", d)
    check("disks/blank", e.get("what") == "clock" and made == ["/dev/vda", "/dev/vdb"], (e, made))
    info("disks/blank", f"막 만든 디스크가 폰에서 차지하는 자리: {[stored_mb(p) for p in d]}MB")
    check("disks/mark-is-gone", not is_new(d[0]) and not is_new(d[1]))
    e, made, text = look("again", d)
    check("disks/made-once", e.get("what") == "clock" and not made, (e, made))

    # 포맷하는 가운데에 전원이 끊긴다
    for target, name in (("/dev/vda", "system"), ("/dev/vdb", "home")):
        for delay in (0, 0.3, 1.0):
            d = disks("cut")
            vm = boot("cut", d, clock=False)
            vm.printed(f"formatting {target}", 240)
            time.sleep(delay)
            vm.cut()
            # 포맷이 끝나기 전에는 새것이라는 글이 남아 있다: mke2fs 가 마지막 4KB 를 건드리지 않는다
            p = d[target == "/dev/vdb"]
            whole_fs = subprocess.run(["e2fsck", "-fn", p], capture_output=True).returncode == 0
            check(f"disks/mark-stays-until-formatted-{name}-{delay}", is_new(p) or whole_fs, (is_new(p), whole_fs))
            e, made, text = look("cut-again", d)
            check(f"disks/cut-while-formatting-{name}-{delay}", e.get("what") == "clock", (e, made))

    # 포맷이 끝나고 표시를 지우기 바로 앞에서 끊긴 디스크: 표시만 지우고 그대로 쓴다
    ids = [fs_id(p) for p in d]
    for p in d:
        mark_new(p)
    e, made, text = look("formatted-but-marked", d)
    check("disks/formatted-but-marked", e.get("what") == "clock" and not made and ids == [fs_id(p) for p in d] and not any(map(is_new, d)), (e, made, ids))

    system = disks("kept")[0]
    make_fs(system, "pocketop-system", {"etc/x": "system"})
    home = blank("home.img", 4, new=False)

    def untouched(name, want, drives=None, **kw):
        before = digest(home)
        e, made, text = look(name, drives or [system, home], **kw)
        wrote = changed(before, home)
        check(f"disks/{name}", e.get("event") == "boot" and e.get("error") == want and "/dev/vdb" not in made and not wrote, (e, wrote[:9]))

    untouched("home-looks-empty", "disk-unknown")
    # 새것이라고 적은 뒤에 늘거나 잘린 디스크
    mark_new(home, 1 << 30)
    untouched("home-marked-for-another-size", "disk-unknown")
    home = blank("home.img", 4)
    os.truncate(home, 5 << 30)
    untouched("home-grown-after-the-mark", "disk-unknown")
    home = blank("home.img", 4)
    os.truncate(home, 3 << 30)
    untouched("home-cut-short-after-the-mark", "disk-unknown")
    home = blank("home.img", 4, new=False)
    write_at(home, 5 * MB, b"photos" * 1000)
    untouched("home-holds-something-unknown", "disk-unknown")
    home = blank("home.img", 4, new=False)
    make_fs(home, "photos", {"ubuntu/a": "mine"})
    untouched("home-of-someone-else", "disk-unknown")
    mark_new(home)
    untouched("home-of-someone-else-marked-new", "disk-unknown")
    write_at(home, 0, bytes(MB))
    untouched("home-of-someone-else-lost-its-head", "disk-unknown")
    home = blank("home.img", 4, new=False)
    make_fs(home, "pocketop-home", {"ubuntu/a": "mine"})
    untouched("disks-swapped", "disk-unknown", [home, system])
    untouched("no-home-disk", "disk-missing", [system])
    # 읽을 때마다 오류가 나는 디스크. 빈 것으로 보면 안 된다
    with open(f"{WORK}/errors", "w") as f:
        f.write('[inject-error]\nevent = "read_aio"\nerrno = "5"\n')
    before = digest(home)
    e, made, text = look("home-cannot-be-read", [system, f"blkdebug:{WORK}/errors:{home}"])
    check("disks/home-cannot-be-read", e.get("error") == "disk-unreadable" and "/dev/vdb" not in made and digest(home) == before, e)


def changed(before, path):
    after = digest(path)
    return [at for at in before.keys() | after.keys() if before.get(at) != after.get(at)]


def names_in(path, folder):
    """전원을 끊은 디스크의 폴더에 든 이름들. 이름은 아직 저널에만 있을 수 있다"""
    subprocess.run(["e2fsck", "-p", path], capture_output=True)
    return subprocess.run(["debugfs", "-R", f"ls -p {folder}", path], capture_output=True, text=True).stdout


def stage_repair():
    """상한 홈을 고친다. 사람의 파일이 남고, 고친 것을 되돌릴 수 있고, 어떤 표시가 있어도 포맷하지 않는다"""
    system = disks("repair")[0]
    # 다 깔렸다고 적혔지만 /sbin/init 이 없는 우분투: 끝까지 가서 no-init 을 말한다
    make_fs(system, "pocketop-system", {"etc/x": "system", "var/lib/pocketop/system": "x"})
    home = blank("home.img", 4, new=False)
    make_fs(home, "pocketop-home", {"ubuntu/a": "mine"})
    write_at(home, 0, bytes(MB))
    # 고쳐 볼 사본이나 되돌리기를 적을 자리가 없으면 홈에 아무것도 쓰지 않는다
    for name, free in (("no-room-to-practice", 0), ("room-runs-out-in-practice", 1 << 20), ("no-room-to-undo", 12 << 20)):
        full = f"{WORK}/full-system.img"
        with open(full, "wb") as f:
            f.truncate(64 * MB)
        make_fs(full, "pocketop-system", {"etc/x": "system"})
        left = int(re.search(r"Free blocks:\s+(\d+)", subprocess.run(["dumpe2fs", "-h", full], capture_output=True, text=True).stdout)[1]) * 4096
        with open(f"{WORK}/filler", "wb") as f:
            f.write(os.urandom(left - free - (300 << 10)))
        subprocess.run(["debugfs", "-w", "-R", f"write {WORK}/filler filler", full], capture_output=True, check=True)
        before = digest(home)
        e, made, text = look(name, [full, home])
        wrote = changed(before, home)
        check(f"disks/{name}", e.get("error") == "disk-unreadable" and not made and not wrote, (e, wrote[:9]))
        if name == "no-room-to-undo":
            check("disks/no-room-is-told", "no room to undo" in e.get("detail", ""), e)
    # 앞 1MB 를 잃은 홈: 사본으로 고친다
    e, made, text = look("home-lost-its-head", [system, home])
    check("disks/home-lost-its-head", "/dev/vdb" not in made and read_file(home, "/ubuntu/a") == "mine", (e, made))
    check("disks/no-init-is-told", e.get("error") == "no-init", e)
    kept = names_in(system, "/var/lib/pocketop")
    check("disks/repair-can-be-undone", "home-before-repair-" in kept, kept)
    check("disks/repair-is-told", re.search(r"boot state=repairing disk=home", text))
    # 새것이라고 적혔지만 무엇이 든 홈. 앞이 멀쩡할 때와 잃었을 때
    mark_new(home)
    e, made, text = look("home-marked-new-but-used", [system, home])
    check("disks/home-marked-new-but-used", "/dev/vdb" not in made and read_file(home, "/ubuntu/a") == "mine", (e, made))
    mark_new(home)
    write_at(home, 0, bytes(MB))
    e, made, text = look("home-marked-new-and-lost-its-head", [system, home])
    check("disks/home-marked-new-and-lost-its-head", "/dev/vdb" not in made and read_file(home, "/ubuntu/a") == "mine", (e, made))
    # 두 디스크가 함께 상해 우분투는 새로 까는 때: 홈을 고치며 남긴 것이 우분투를 푸는 것을 막지 않고, 푼 뒤에도 남는다
    write_at(home, 0, bytes(MB))
    system = blank("repair-system.img", SYSTEM_GB)
    vm = boot("reinstall-with-a-broken-home", [system, home])
    e = vm.wait(lambda e: e.get("state") == "failed" or of("install", what="system")(e), 900) or {}
    told = re.search(r"boot state=repairing disk=home", vm.text())
    time.sleep(8)  # 저널이 디스크에 닿게
    vm.cut()
    check("disks/reinstall-with-a-broken-home", told and e.get("what") == "system" and read_file(home, "/ubuntu/a") == "mine", e)
    kept = names_in(system, "/.pocketop-repair")
    check("disks/reinstall-keeps-the-undo", "home-before-repair-" in kept, kept)


def stage_source():
    """처음 받는 우분투를 믿는 두 길과, 믿지 않는 때"""
    listed = "SHA256SUMS"
    base = re.search(r"(?m)^BASE_FILE=(.*)$", open(f"{VM}/system/SOURCE").read())[1]
    failed = of("install", state="failed")

    net.asked.clear()  # 앞 단계도 우분투를 받는다
    vm = boot("no-clock", disks("source"), clock=False)
    e = vm.wait(failed, 400) or {}
    check("source/no-clock", e.get("error") == "clock" and base not in str(net.asked), e)
    vm.clock = True
    vm.ask(do="time", ms=int(time.time() * 1000))
    e = vm.wait(of("install", what="unpack"), 600)
    check("source/clock-came-late", e and any(a.endswith(base) for a in net.asked) and not any(a.endswith(listed) for a in net.asked), e)
    vm.cut()

    # 박아 둔 파일이 저장소에서 사라졌다: 우분투가 서명한 목록에서 고른다
    old = "ubuntu-base-26.04.0-base-arm64.tar.gz"
    vm = boot("newer", disks("source"), initrd=with_source(BASE_FILE=old, BASE_SHA256="0" * 64))
    e = vm.wait(lambda e: failed(e) or of("install", what="unpack")(e), 600) or {}
    used = re.search(r"using (\S+) from the signed list", vm.text())
    check("source/newer-from-the-signed-list", e.get("what") == "unpack" and used and used[1] == base, (e, used and used[0]))
    vm.cut()

    # 그렇게 고른 것(크기를 모른다)을 다 받은 뒤에 끊겼다: 다시 받지도, 네트워크 탓이라며 되풀이하지도 않는다.
    # 저장소의 것보다 긴 엉뚱한 파일이 있으면(서버의 답은 416) 처음부터 받는다
    whole_base = open(f"/cache/cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/{base}", "rb").read()
    picked = f"BASE_FILE={base}\nBASE_SHA256={hashlib.sha256(whole_base).hexdigest()}\nBASE_SIZE=\n"
    for name, held in (("cut-after-the-download", whole_base), ("longer-than-the-real-one", bytes(MB) + whole_base)):
        d = disks("source")
        make_fs(d[0], "pocketop-system", {".pocketop/picked": picked, f".pocketop/{base}": held})
        net.asked.clear()
        vm = boot(name, d, initrd=with_source(BASE_FILE=old, BASE_SHA256="0" * 64))
        e = vm.wait(lambda e: failed(e) or of("install", what="unpack")(e), 600) or {}
        retried, asked = len(re.findall("install state=retrying", vm.text())), sum(a.endswith(base) for a in net.asked)
        want = (0, 0) if held is whole_base else (1, 2)
        check(f"source/{name}", e.get("what") == "unpack" and (retried, asked) == want, (e, retried, asked))
        vm.cut()

    def refused(name, faults, want, **kw):
        net.faults = faults
        vm = boot(name, disks("source"), **kw)
        e = vm.wait(lambda e: failed(e) or of("install", what="unpack")(e), 900) or {}
        vm.cut()
        net.faults = {}
        check(f"source/{name}", e.get("state") == "failed" and e.get("error") == want, e)

    refused("list-was-changed", {listed: "corrupt"}, "signature", initrd=with_source(BASE_FILE=old))
    refused("list-signed-by-another-key", {}, "signature", initrd=with_source(BASE_FILE=old, BASE_SIGNER="0" * 40))
    refused("base-was-changed", {".tar.gz": "corrupt"}, "signature")

    net.faults = {".tar.gz": 404}
    net.asked.clear()
    vm = boot("base-is-gone", disks("source"))
    e = vm.wait(of("install", state="retrying"), 400) or {}
    time.sleep(20)
    check("source/base-is-gone", e.get("error") == "network" and e.get("retry_s") and len(net.asked) < 20, (e, len(net.asked)))
    net.faults = {}
    e = vm.wait(of("install", what="unpack"), 400)
    check("source/base-came-back", e, e)
    vm.cut()


def at(what, percent=None, share=None, after=0):
    """install 의 그 걸음에서 그만큼 갔을 때"""
    def when(e):
        if e["event"] != "install" or e.get("what") != what or e["state"] != "running":
            return False
        if share is not None:
            return e.get("total") and e.get("bytes", 0) >= e["total"] * share
        return percent is None or e.get("percent", -1) >= percent
    when.label = f"{what} {percent if percent is not None else share or ''}+{after}s"
    when.after = after
    return when


# 전원이 끊기면 위험한 곳. 통으로 까는 동안 여기마다 디스크의 사본을 뜨고, 끊는 시험은 그 사본에서 잇는다
SYSTEM_CUTS = {
    "formatted": at("ubuntu"),
    "unpacking": at("unpack", after=3), "unpacking-later": at("unpack", after=12),
    "system-unpack": at("system-setup", percent=20), "system-setup": at("system-setup", percent=60),
    "system-late": at("system-setup", percent=93),
}
DESKTOP_CUTS = {
    "desktop-download": at("desktop", percent=60), "desktop-early": at("desktop-setup", percent=12),
    "desktop-unpack": at("desktop-setup", percent=40), "desktop-setup": at("desktop-setup", percent=70),
    "desktop-late": at("desktop-setup", percent=96),
}
BEGUN = lambda e: e["event"] == "install" and e.get("what", "").startswith("desktop")
INSTALLED = of("install", state="done")


def saved(name):
    return [f"{WORK}/saved-{name}-{d}.img" for d in ("system", "home")]


def through(name, drives, cuts, until, limit, **kw):
    """끊지 않고 until 까지 깔며 cuts 마다 사본을 뜬다. (켜진 가상 머신, 사본을 뜨느라 멈춘 초)"""
    vm, paused = boot(name, drives, **kw), 0
    for cut, when in cuts.items():
        e = vm.wait(lambda e: when(e) or until(e) or of("install", state="failed")(e), limit)
        if not check(f"{name}/reach-{cut}", e and when(e), e or vm.last or vm.text()[-1500:]):
            if e and until(e):
                continue
            vm.cut()
            raise Stop
        time.sleep(when.after)
        began = time.time()
        vm.copy_disks(saved(cut))
        paused += time.time() - began
    e = vm.wait(lambda e: until(e) or of("install", state="failed")(e), limit)
    if not check(f"{name}/finished", e and until(e), e or vm.last or vm.text()[-1500:]):
        vm.cut()
        raise Stop
    return vm, paused


def resume(cut, until, limit, **kw):
    """그 자리에서 전원이 끊긴 디스크로 다시 켜서 끝까지. 도는 디스크는 사본의 사본이 아니라 사본 그것이다"""
    vm = boot(f"after-{cut}", saved(cut), **kw)
    e = vm.wait(lambda e: until(e) or of("install", state="failed")(e), limit)
    if not check(f"cut/{cut}/finished", e and until(e), e or vm.last or vm.text()[-1500:]):
        vm.cut()
        raise Stop
    formatted = re.findall(r"formatting (/dev/vd.)", vm.text())
    check(f"cut/{cut}/nothing-formatted-again", not formatted, formatted)
    return vm


def whole(vm, stage):
    """깔린 것이 온전한지 게스트 안에서 처음부터 센다. 설치 스크립트의 셈을 쓰지 않는다"""
    code, out = vm.sh("dpkg --audit; dpkg-query -W -f='${db:Status-Status} ${Package}\\n' | grep -v '^installed ' | grep -v '^config-files '")
    check(f"{stage}/no-half-installed-packages", out == "", out[:500])
    names = [n for n in re.sub("#.*", "", open(f"{VM}/system/packages/{stage}.list").read()).split()]
    code, out = vm.sh(f"for p in {' '.join(names)}; do dpkg-query -W -f='${{db:Status-Status}}' $p | grep -qx installed || echo $p; done")
    check(f"{stage}/all-listed-packages", out == "", out[:500])
    # 깔린 모든 파일의 md5. 일부러 뺀 자리와 설정 파일 말고는 하나도 달라서는 안 된다
    code, out = vm.sh("dpkg --verify | awk '$2 != \"c\"' | grep -vE '/usr/share/(man|doc|info|lintian|locale|qt6/translations|vulkan/icd\\.d)/|/libvulkan_[^/]*$'", timeout=3600)
    check(f"{stage}/files-match-the-packages", out == "", out[:500])
    code, out = vm.sh("find /etc /usr /var/lib/dpkg -xdev -type f -size 0 -newer /etc/hostname -printf '%p\\n' | head -40")
    info(f"{stage}/empty-files", out.replace("\n", " "))


def system_ok(vm):
    whole(vm, "system")
    code, out = vm.sh("id; echo $HOME; pwd; sudo -n id -u; ls -ld $HOME; ls -A $HOME; locale; date +%Z", user="ubuntu")
    want = ["uid=1000(ubuntu)", "/home/ubuntu", "\n0\n", ".bashrc", "LANG=ko_KR.UTF-8", "KST"]
    check("system/user", all(w in out for w in want) and "Cannot" not in out, out)
    code, out = vm.sh("findmnt -no SOURCE,OPTIONS /; findmnt -no SOURCE,OPTIONS /home; awk -F: '$2 !~ /^[!*]/' /etc/shadow; cat /etc/machine-id")
    check("system/disks", "/dev/vda" in out and "/dev/vdb" in out and re.search(r"(?m)^[0-9a-f]{32}$", out), out)
    code, out = vm.sh("timeout 300 systemctl is-system-running --wait; systemctl --failed --no-legend --plain; resolvectl query archive.ubuntu.com | head -1", timeout=900)
    check("system/running", "running" in out.split()[0] and "192.0.2.2" in out, out)
    code, out = vm.sh("cat /proc/swaps; ss -lnt 2>/dev/null || cat /proc/net/tcp")
    check("system/zram", "zram0" in out, out)


def stage_system():
    """우분투의 뼈대까지: 통으로 깔고, 위험한 자리마다 끊긴 디스크에서 다시 끝낸다"""
    d, start = disks("system"), time.time()
    cuts = SYSTEM_CUTS if not os.environ.get("FEW_CUTS") else {k: SYSTEM_CUTS[k] for k in ("unpacking", "system-setup")}
    vm, paused = through("system", d, cuts, BEGUN, 1800)
    info("system/time", f"{time.time() - start - paused:.0f}초(에뮬레이션), 디스크 {[stored_mb(p) for p in d]}MB")
    system_ok(vm)
    took = vm.power_off()
    check("system/power-off", took is not None, f"{took}초")
    stage_system_cuts(cuts)


def stage_installed():
    """뼈대까지 깔린 디스크 하나로: 틀린 언어와 시간대, 상한 꾸러미, 폰의 폴더가 잘못 붙은 때"""
    d = disks("installed")
    vm, _ = through("installed", d, {}, BEGUN, 1800)
    vm.power_off()
    names(d)
    broken_file(d)
    phone(d)


def build_swap():
    """앱 쪽(swap-host)과 게스트에 넣을 경합 시험을 짓는다"""
    src, warn = f"{VM}/swap", ["-O2", "-Wall", "-Wextra", "-Werror", "-pthread"]
    subprocess.run(["gcc", *warn, "-o", f"{WORK}/swap-host", f"{src}/swap-host.c", f"{src}/swap_host.c"], check=True)
    subprocess.run(["gcc", *warn, "-I", src, "-o", f"{WORK}/host_test", f"{src}/test/host_test.c", f"{src}/swap_host.c"], check=True)
    subprocess.run(["gcc", "-static", *warn, "-o", f"{WORK}/swap_race", f"{src}/test/swap_race.c"], check=True)


def stage_swap():
    """폰의 램을 스왑으로 (vm/swap): 그 폰의 모양으로 뼈대까지 깔고, 값이 맞는지, 버린 자리를 돌려주는지, 앱이 더 담지 않을 때 잃는 것이 없는지,
    앱이 잇지 않아도 켜지는지"""
    build_swap()
    # 앱 쪽만 이 기계의 빠르기로: 담은 것이 폰의 zram(여기서는 이 기계의 스왑)으로 나가는 사이의 경합. 보내지 않을 때와 빠르기를 견준다
    for after in 0, 20:
        r = subprocess.run([f"{WORK}/host_test", "20", str(after)], capture_output=True, text=True)
        got = dict(re.findall(r"(\w+)=(\d+)", r.stdout))
        check(f"swap/host-only-{after}ms", r.returncode == 0 and (int(got["out_mb"]) >= 64 or not after), r.stdout + r.stderr)
        info(f"swap/host-only-{after}ms", r.stdout)
    # 폰의 남은 메모리가 선 언저리에서 출렁일 때: 조금 풀렸다 곧 다시 차도 게스트를 끝없이 세워 두지 않는다
    for step in ["0"], ["10"], ["12", "0"]:
        r = subprocess.run([f"{WORK}/host_test", "flutter", *step], capture_output=True, text=True)
        check(f"swap/flutter-{'-'.join(step)}", r.returncode == 0, r.stdout + r.stderr)
    d = disks("swap")
    vm, _ = through("swap", d, {}, BEGUN, 1800, swap=1024)
    host = lambda key: int(re.findall(rf" {key}=(\d+)", open(vm.swap_log).read())[-1])
    held = lambda: host("held_kb") // 1024
    stat = lambda: {k: int(v) for k, v in re.findall(r"(\w+)=(\d+)(?= )", vm.sh("cat /sys/block/pswap0/pocketop/stat")[1])}
    on = "swapoff /dev/pswap0; mkswap -q /dev/pswap0 && swapon -p 50 /dev/pswap0"
    e = vm.wait(of("swap"), 300)
    check("swap/on", e and e.get("state") == "on" and str(e.get("mb")) == "1024", e)
    check("swap/only-this-one", vm.sh("swapon --noheadings --show=NAME,PRIO")[1].split() == ["/dev/pswap0", "50"], vm.sh("cat /proc/swaps")[1])
    check("swap/window", int(vm.sh("cat /sys/class/misc/pocketop-window/size")[1], 0) == 638 * MB, vm.sh("cat /sys/class/misc/pocketop-window/size")[1])
    vm.put("/run/swap_race", open(f"{WORK}/swap_race", "rb").read())
    code, out = vm.sh("""swapoff /dev/pswap0; cd /dev/shm; for i in 0 1 2 3; do head -c 48M /dev/urandom > r$i; done
        for i in 0 1 2 3; do (dd if=r$i of=/dev/pswap0 bs=1M seek=$((i * 200)) conv=fsync status=none; blockdev --flushbufs /dev/pswap0
            dd if=/dev/pswap0 bs=64k skip=$((i * 3200)) count=768 status=none | cmp - r$i && echo same) & done; wait
        blkdiscard -o 0 -l 48M /dev/pswap0; blockdev --flushbufs /dev/pswap0; dd if=/dev/pswap0 bs=1M count=48 status=none | cmp -n 50331648 - /dev/zero && echo empty
        rm -f r?; blkdiscard /dev/pswap0; """ + on, timeout=1200)
    check("swap/data", out.split().count("same") == 4 and "empty" in out.split(), out)
    # 제 쪽만 내보낸다: 160MB 를 만들고 그 묶음에서만 거둔다
    fill = """echo +memory > /sys/fs/cgroup/cgroup.subtree_control; mkdir -p /sys/fs/cgroup/pt
        sh -c 'echo $$ > /sys/fs/cgroup/pt/cgroup.procs; head -c 160M /dev/urandom > /dev/shm/r; sha256sum /dev/shm/r > /run/sum'
        echo 160M > /sys/fs/cgroup/pt/memory.reclaim"""
    verify = "sha256sum -c /run/sum && rm /dev/shm/r && echo same"
    vm.sh(fill)
    time.sleep(3)
    full, same = held(), vm.sh(verify)[1]
    time.sleep(5)
    check("swap/freed-is-given-back", full > 120 and "same" in same.split() and held() <= 40, f"앱 {full}MB → {held()}MB {same}")   # 앱은 되쓰려고 32MB 까지 쥔다
    # 폰의 메모리가 모자라 앱이 더 담지 않는다: 게스트는 램에 둔다. 담는 것이 늘지 않고, 값이 그대로고, 풀리면 다시 나간다
    vm.swap.send_signal(signal.SIGUSR1)
    time.sleep(2)
    before = held()
    vm.sh(fill)
    time.sleep(3)
    stuck, refused, told, same = held(), stat()["refused"], host("full"), vm.sh(verify)[1]
    check("swap/full-keeps-everything", stuck <= before + 4 and refused > 0 and told == 1 and "same" in same.split(), f"앱 {before}MB → {stuck}MB, 거절 {refused} {same}")
    race = lambda least, what: "rc=0" in what[0] and what[1]["reused"] >= least and what[1]["freed"] > 1000

    def racing(secs=40, before="true", how=""):
        old = stat()
        got = vm.sh(f"{before}; /run/swap_race 4 2 {secs} {how}; echo rc=$?")[1]
        return got, {k: v - old[k] for k, v in stat().items() if k in ("reads", "writes", "freed", "free_ops", "reused", "refused", "held")}
    vm.swap.send_signal(signal.SIGUSR2)
    time.sleep(1)
    vm.sh(fill)
    time.sleep(3)
    after, same = held(), vm.sh(verify)[1]
    check("swap/again-after-full", host("full") == 0 and after > 120 and "same" in same.split(), f"앱 {after}MB {same}")
    # 16MB(4096쪽)를 통째로 내보냈다 되찾는 폴트의 수: 16KB 씩이면 1024번, 4KB 씩이면 4096번. 스왑이 제 크기일 때 본다: 작고 조각나면 이어진 자리가 없다
    got = vm.sh("/run/swap_race 1 1 1 big")[1]
    check("swap/back-four-pages-at-once", 0 < int((re.findall(r" back=(\d+)", got) or [0])[0]) <= 1100 and "bad=0" in got, got)
    # 놓는 사이에 다시 쓰인 자리가 지워지지 않는 것. 스왑을 작게 해 같은 자리가 자꾸 다시 쓰이게 한다. 늦출수록 되쓰임이 표시보다 앞서는 일이 잦다
    vm.sh("swapoff /dev/pswap0; mkswap -q /dev/pswap0 12288 && swapon -p 50 /dev/pswap0")
    # 0 과 10 은 폰에서 쓰는 빠르기라 값만 본다: 에뮬레이션에서는 되쓰임이 한 번도 앞서지 않는 때가 있다
    for delay, least in (0, 0), (10, 0), (1000, 100):
        got = racing(before=f"echo {delay} > /sys/module/pocketop_swap/parameters/free_delay_ms")
        check(f"swap/race-{delay}ms", race(least, got), got)
    # 여러 쪽을 한 번에 내보내고 되찾는 것이 놓기와 섞일 때
    got = racing(how="big")
    check("swap/race-large", race(0, got), got)
    # 받았다 말았다 하는 동안에도. 어쩌다 짧게 막히면(3초까지) 기다리기만 하고 하나도 돌려보내지 않는다: 돌려보낸 쪽은 자리를 쥔다. 오래 막히면 돌려보낸다
    vm.sh("echo 10 > /sys/module/pocketop_swap/parameters/free_delay_ms")

    def flipping(shut, open_):
        done = threading.Event()

        def flip():
            while not done.wait(open_):
                vm.swap.send_signal(signal.SIGHUP)   # 비워 둔 메모리가 남아 있어도 받지 않는다
                time.sleep(shut)
                vm.swap.send_signal(signal.SIGUSR2)
        t = threading.Thread(target=flip, daemon=True)
        t.start()
        got = racing()
        done.set()
        t.join()
        return got
    got = flipping(0.7, 3.5)   # 3초 넘게 풀려 있어야 다시 0 부터 센다
    check("swap/race-while-shortly-full", race(0, got) and got[1]["held"] > 0 and got[1]["refused"] == 0, got)
    got = flipping(5, 0.7)
    check("swap/race-while-full-comes-and-goes", race(0, got) and got[1]["refused"] > 0, got)
    out = max(int(k) for k in re.findall(r" out_kb=(\d+)", open(vm.swap_log).read()))
    check("swap/held-goes-to-the-host-swap", out > 16 * 1024, f"{out // 1024}MB")
    bad = vm.sh("dmesg | grep -E 'WARNING:|BUG:|Oops|Unable to handle|Read-error'")[1]
    check("swap/kernel-log", not bad, bad[:800])
    vm.power_off()
    check("swap/host-ends-with-the-guest", vm.swap.returncode == 0, open(vm.swap_log).read().splitlines()[-1])
    # 앱이 끊기면 기다리는 프로그램은 오류를 받는다: 틀린 값을 받지 않는다
    vm = boot("swap-lost", d, swap=1024)
    e = vm.wait(of("swap"), 300)
    if not check("swap/on-again", e and e.get("state") == "on", f"{e} | {open(vm.swap_log).read()[-300:]}"):   # 붙지 않았으면 아래는 뜻이 없다: 자료가 램에 있다
        print(vm.sh("cat /proc/swaps; dmesg | tail -30; journalctl -b --no-pager -u pocketop-swap -u pocketop-relay | tail -30")[1], flush=True)
        vm.cut()
        raise Stop
    vm.sh(fill)
    time.sleep(3)
    lost = held()
    check("swap/lost-was-out", lost > 120, f"앱 {lost}MB")   # 정말 앱에만 있을 때 끊는다
    vm.swap.kill()
    code, out = vm.sh("sha256sum -c /run/sum; echo rc=$?")
    check("swap/lost-is-an-error-not-a-wrong-value", "rc=0" not in out and ("error" in out.lower() or "rc=135" in out), out)
    vm.cut()
    # 앱이 잇지 않아도 우분투는 켜지고, 기다리다 만 뒤에는 압축으로 버틴다
    vm = boot("swap-absent", d, swap=1024, attach=False, kernel_args="systemd.setenv=POCKETOP_SWAP_WAIT=20")
    check("swap/boots-without-the-app", vm.wait(BEGUN, 900))
    e = vm.wait(of("swap"), 300)
    check("swap/absent-is-told", e and e.get("state") == "failed" and e.get("error") == "not-attached", e)
    check("swap/absent-has-zram", "zram0" in vm.sh("cat /proc/swaps")[1], vm.sh("cat /proc/swaps")[1])
    vm.power_off()


def names(d):
    """앱이 넘긴 언어와 시간대를 그대로 믿지 않는다. 시간대는 켤 때마다 맞춘다"""
    for tz, want in (("Asia/Calcutta", "IST"), ("../../etc/passwd", "UTC"), ("Asia/Nowhere", "UTC"), ("", "UTC")):
        vm = boot("tz", d, kernel_args=f"pocketop.tz={tz}" if tz else "")
        vm.wait(BEGUN, 900)
        code, out = vm.sh("date +%Z; readlink /etc/localtime; . /etc/default/locale; echo $LANG")
        check(f"names/tz-{tz or 'missing'}", out.split()[0] == want and "passwd" not in out and "ko_KR.UTF-8" in out, out)
        # 폰을 붙이기 전에는 빈 폴더로 보이지 않는다: relay 가 뜬 뒤에는 root 가 물어도 오류다(처음 한 번은 끊겼다고, 그 뒤로는 입출력 오류). 그 밑의 폴더는 relay 가 뜨기 전을 위해 닫혀 있다.
        # 먼저 깔린 디스크에 열린 채로 있던 것도 닫힌다: 앞에서 켠 것이 끝에 열어 두었다
        under = "mkdir -p /run/under; mount --bind / /run/under; "
        code, out = vm.sh(under + "for i in 1 2 3; do LANG=C ls /mnt/phone 2>&1 && echo OPEN; done; stat -c %a /run/under/mnt/phone")
        check(f"phone/closed-before-the-mount-{tz or 'missing'}", "OPEN" not in out and out.count("Input/output error") >= 2 and out.endswith("\n0"), out)
        vm.sh("chmod 755 /run/under/mnt/phone; sync")
        vm.cut()


def broken_file(d):
    """깔다 끊겨 파일 하나가 비었는데 장부는 온전한 디스크. 그 꾸러미를 다시 받아 고친다. 앱은 받는 걸음에서만 모바일 데이터를 살피므로,
    받는 동안의 걸음은 system 이어야 한다. 네트워크가 없으면 포기하지 않고 기다린다"""
    vm = boot("broken-file", d)
    vm.wait(BEGUN, 900)
    # 뼈대를 다 깔기 전에는 우분투를 다 풀었다는 표시(.pocketop/base)가 늘 남아 있다
    vm.sh("mkdir -p /.pocketop; : > /.pocketop/base; cd /var/lib/pocketop; rm system given-system; : > doing-system; f=$(dpkg -L iproute2 | grep -m1 bin/bridge); : > $f; echo $f > /root/broken; sync")
    vm.cut()
    net.faults = {".deb": 404}
    vm = boot("broken-file", d)
    e = vm.wait(of("install", state="retrying", what="system", retry_s=10), 900)  # 되풀이할수록 더 기다린다
    check("system/broken-file-waits-for-the-network", e and e["error"] == "network" and e["what"] == "system", e or vm.last)
    net.faults = {}
    e = vm.wait(lambda e: BEGUN(e) or of("install", state="failed")(e), 900)
    got = [e for e in vm.events if e.get("total") and e.get("bytes")]
    check("system/broken-file-is-downloaded-in-a-download-step", got and {e["what"] for e in got} == {"system"}, got[-3:])
    code, out = vm.sh("f=$(cat /root/broken); echo $f; test -s $f && dpkg --verify iproute2 | grep -v ' c ' | grep $f")
    check("system/broken-file-is-repaired", BEGUN(e or {"event": ""}) and out.count("\n") == 0 and out.startswith("/"), (e, out))
    vm.cut()


def phone(d):
    """폰의 저장소가 initrd 에 잘못 붙어 있으면 지우거나 넘어가지 않고 멈춘다. 진짜 9P 로 붙이고, 서버는 지우라고 하면 정말 지운다.
    d: 뼈대까지 깔린 디스크. init 이 부르는 mount 를 가로채, 어느 것을 붙인 바로 뒤에 폰을 끼운다"""
    def sneak(name, drives, after, place, guarded=True):
        shutil.rmtree(f"{WORK}/phone", ignore_errors=True)
        os.makedirs(f"{WORK}/phone")
        files = marker9p.MarkerServer(f"{WORK}/phone")
        # 읽기 전용으로 살펴보느라 붙인 것에는 끼우지 않는다
        hook = (f'mount() {{ busybox mount "$@" || return; case " $* " in *" ro "*) ;; *" {after} "*) '
                f'busybox mkdir -p {place}; force9p {place};; esac; }}')
        vm = boot(name, drives, initrd=with_source(hook, guarded))
        files.connect(vm.cid)
        e = vm.wait(lambda e: e["event"] == "boot" and e["state"] in ("ok", "failed"), 900) or {}
        time.sleep(3)
        vm.cut()
        if not guarded:
            check(f"phone/{name}", files.removed and not files.intact(), (e, files.removed[:3]))
            return
        check(f"phone/{name}", files.mounted.is_set() and files.intact() and e.get("error") == "unexpected-mount" and place in e.get("detail", ""),
              (e, files.mounted.is_set(), files.removed))

    sneak("left-in-the-initrd", d, "/system/home", "/mnt/phone")
    sneak("left-in-ubuntu", d, "/system/home", "/system/mnt/phone")
    sneak("left-in-run", d, "/system/home", "/run/phone")
    # 홈만 새것: 사람의 홈을 만드는 자리
    sneak("where-the-home-is-made", [d[0], blank("new-home.img", 4)], "/system/home", "/system/home/.ubuntu-new")
    sneak("lost-without-the-guard", [d[0], blank("new-home.img", 4)], "/system/home", "/system/home/.ubuntu-new", guarded=False)
    # 우분투만 다시 깔기: 푸는 자리
    make_fs(used := blank("used-home.img", 4, new=False), "pocketop-home", {"ubuntu/mine": "kept"})
    sneak("where-ubuntu-is-unpacked", [blank("again-system.img", SYSTEM_GB), used], "/system", "/system/.pocketop/new/usr/phone")
    check("phone/home-is-kept", read_file(used, "/ubuntu/mine") == "kept")


# 끊긴 자리에서 이을 때 함께 넘겨 보는 틀린 언어와 시간대
ODD_ARGS = {"unpacking": "pocketop.lang=xx_YY.UTF-8", "system-setup": "pocketop.lang=../../etc/passwd pocketop.tz=/etc/passwd", "unpacking-later": ""}


def stage_cut(cut):
    """그 자리에서 뜬 사본을 이어서 끝낸다. 뼈대의 것은 뼈대까지, 데스크탑의 것은 데스크탑까지"""
    if cut in DESKTOP_CUTS:
        vm = resume(cut, INSTALLED, 3 * 3600)
        whole(vm, "desktop")
    else:
        args = ODD_ARGS.get(cut)
        # 우분투만 다시 까는 때: 새 system.img 에 쓰던 home.img
        used = cut == "unpacking"
        if used:
            make_fs(blank(os.path.basename(saved(cut)[1]), HOME_GB, new=False), "pocketop-home", {"ubuntu/mine": "kept\n"})
        vm = resume(cut, BEGUN, 1800, **({} if args is None else {"kernel_args": args}))
        whole(vm, "system")
        if used:
            out = vm.sh("cat /home/ubuntu/mine; ls -A /home/ubuntu")[1]
            check("cut/used-home-is-kept", out.split() == ["kept", "mine"], (out, vm.last.get("boot")))
        if args is not None:
            code, out = vm.sh(". /etc/default/locale; echo $LANG; date +%Z; locale 2>&1 | grep -c Cannot; cat /etc/dpkg/dpkg.cfg.d/pocketop-lang")
            check(f"names/lang '{args}'", out.split()[:3] == ["en_US.UTF-8", "UTC", "0"] and "passwd" not in out, out.split())
    vm.cut()
    for p in saved(cut):
        os.unlink(p)


def stage_system_cuts(cuts=None):
    for cut in cuts or SYSTEM_CUTS:
        stage_cut(cut)


def stage_full():
    """빈 디스크에서 데스크탑까지 통으로. 걸린 시간, 받은 양, 디스크의 크기를 재고 끊는 자리마다 사본을 남긴다"""
    d, start = disks("full"), time.time()
    net.sent = 0
    vm, paused = through("full", d, SYSTEM_CUTS | DESKTOP_CUTS, INSTALLED, 4 * 3600)
    info("full/time", f"{time.time() - start - paused:.0f}초(에뮬레이션, 사본을 뜬 {paused:.0f}초는 뺌)")
    seen = {}
    for e in vm.events:
        if e["event"] == "install":
            seen.setdefault(e["what"], e["at"])
    info("full/steps", {k: round(v) for k, v in seen.items()})
    got = net.sent / 1e6
    source = dict(re.findall(r"(?m)^(\w+)=(\d+)$", open(f"{VM}/system/SOURCE").read()))
    info("full/received", f"{got:.0f}MB")
    check("full/said-download", got <= int(source["DOWNLOAD_MB"]) <= got * 1.3, (got, source["DOWNLOAD_MB"]))
    check("full/said-disk", stored_mb(d[0]) <= int(source["DISK_MB"]), (stored_mb(d[0]), source["DISK_MB"]))
    whole(vm, "desktop")
    system_ok(vm)
    # 까는 동안 떠 있던 사용자의 systemd 가, 다시 켜지 않아도 새로 깔린 소리를 띄운다. 다른 단계는 모두 다시 켠 뒤라 이것을 보지 못한다
    code, out = vm.sh(LOGIN + "; pactl list short sinks | grep -ow pocketop | head -1", user="ubuntu", how="pty", timeout=900)
    check("full/sound-without-a-reboot", out.split() == LOGGED_IN + ["pocketop"], out)
    info("full/state", vm.sh("ls /var/lib/pocketop; ls /var/cache/apt/archives | wc -l; df -m / /home")[1])
    took = vm.power_off()
    check("full/power-off", took is not None, f"{took}초")
    # 다 깐 뒤에는 다시 받지 않는다
    net.asked.clear()
    vm = boot("full-second", d)
    e = vm.wait(INSTALLED, 900)
    check("full/second-boot-has-nothing-to-do", e and not net.asked, (e, net.asked[:5]))
    e = vm.last.get("boot")
    check("full/second-boot-disks", e and e == dict(e, state="ok", system="clean", home="clean"), e)
    vm.power_off()
    info("full/disks", f"{[stored_mb(p) for p in d]}MB")
    os.makedirs(DONE, exist_ok=True)
    for path, name in zip(d, ("system.img", "home.img")):
        os.replace(path, f"{DONE}/{name}")


def stage_desktop_cuts():
    for cut in DESKTOP_CUTS:
        stage_cut(cut)


def stage_marks():
    """데스크탑을 다 깔고 표시를 적는 바로 앞뒤에 끊긴다. full 이 다 깐 디스크로 흉내 낸다"""
    # 표시는 sync 사이에 하나씩 적히므로 끊긴 디스크는 이 셋 가운데 하나다
    state = "cd /var/lib/pocketop; : > doing-desktop; "
    for name, script in (("nothing-marked", state + "rm given-desktop desktop"), ("half-marked", state + "rm desktop"), ("marked", state)):
        copy = saved(name)
        for a, b in zip((f"{DONE}/system.img", f"{DONE}/home.img"), copy):
            subprocess.run(["cp", "--sparse=always", a, b], check=True)
        vm = boot(name, copy)
        vm.wait(INSTALLED, 900)
        vm.sh(script + "; sync")
        vm.cut()
        vm = resume(name, INSTALLED, 3600)
        whole(vm, "desktop")
        vm.cut()
        for p in copy:
            os.unlink(p)


KDE = "ps -eo user:12,comm --no-headers | awk '$1 == \"ubuntu\"' | sort | uniq -c"


def stage_update():
    """전에 다 깔린 우분투(full 이 남긴 것)를 지금의 initrd 로 켠다: 목록에 더한 것이 마저 깔리고, 다시 켠 뒤 커널의 값과 소리의 권한이 걸리고,
    ssh 와 소리가 되는지. 갱신한 디스크는 updated/ 에 남긴다: vm/session/phone/desktop-test.sh 에 주면 그 위의 둘째 모니터를 본다"""
    os.makedirs(f"{WORK}/updated", exist_ok=True)
    d = [f"{WORK}/updated/{n}" for n in ("system.img", "home.img")]
    for path, name in zip(d, ("system.img", "home.img")):
        subprocess.run(["cp", "--sparse=always", f"{DONE}/{name}", path], check=True)
    vm = boot("update", d)
    e = vm.wait(lambda e: of("install", state="done")(e) or of("install", state="failed")(e), 3600)
    if not check("update/finished", e and e["state"] == "done", e or vm.last):
        vm.cut()
        raise Stop
    whole(vm, "desktop")
    vm.power_off()
    vm = boot("updated", d)
    vm.wait(of("install", state="done"), 900)
    want = {"fs.inotify.max_user_watches": "65536", "fs.protected_symlinks": "1", "fs.protected_hardlinks": "1", "fs.protected_fifos": "1", "fs.protected_regular": "2"}
    code, out = vm.sh(f"systemctl is-active systemd-sysctl; sysctl {' '.join(want)}")
    check("update/kernel-values", out.splitlines() == ["active", *(f"{k} = {v}" for k, v in want.items())], out)
    info("update/kernel-values", vm.sh("journalctl -b -u systemd-sysctl -o cat --no-pager")[1].replace("\n", " | "))
    code, out = vm.sh("echo fs.inotify.max_user_watches=524288 > /etc/sysctl.d/40-max-user-watches.conf; systemctl restart systemd-sysctl; sysctl -n fs.inotify.max_user_watches")
    check("update/the-person-wins", out == "524288", out)
    # 값이 정말 듣는지: 남이 /tmp 에 둔 링크는 root 도 따라가지 않는다
    code, out = vm.sh("echo secret > /root/s; chmod 644 /root/s; chmod 755 /root; setpriv --reuid=1000 --clear-groups ln -s /root/s /tmp/link; cat /tmp/link 2>&1")
    check("update/links-of-others", "secret" not in out and out, out)
    code, out = vm.sh("""export XDG_RUNTIME_DIR=/run/user/1000; for i in $(seq 60); do pactl list short sinks 2>/dev/null | grep -qw pocketop && break; sleep 5; done
        timeout 60 pw-play --volume 0.1 /usr/share/sounds/freedesktop/stereo/bell.oga; echo played $?; systemctl --user --failed --no-legend --plain
        for p in $(pgrep -x 'pipewire|wireplumber|pipewire-pulse'); do for t in /proc/$p/task/*; do case $(cat $t/comm) in data-loop*) chrt -p ${t##*/} | head -1 | sed 's/.*: //;s/|.*//' ;; esac; done; done""", user="ubuntu", timeout=900)
    played, *loops = out.splitlines()
    check("update/sound", played == "played 0" and len(loops) >= 2 and set(loops) == {"SCHED_FIFO"}, out)
    code, out = vm.sh(LOGIN, user="ubuntu", how="pty", timeout=900)
    check("update/terminal", out.split() == LOGGED_IN, out)
    # 사람이 깐 ssh 서버로 들어오기
    code, out = vm.sh("DEBIAN_FRONTEND=noninteractive; export DEBIAN_FRONTEND; (apt-get -q update && apt-get -qy install --no-install-recommends openssh-server) > /tmp/ssh.log 2>&1 || tail -3 /tmp/ssh.log; systemctl start ssh; systemctl is-active ssh", timeout=1800)
    check("update/ssh-server", out.endswith("active"), out)
    code, out = vm.sh("""d=$(mktemp -d); ssh-keygen -qt ed25519 -N '' -f $d/k; mkdir -pm 700 ~/.ssh; cp $d/k.pub ~/.ssh/authorized_keys
        ssh -i $d/k -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR ubuntu@127.0.0.1 'id -un; echo $XDG_RUNTIME_DIR'; rm -r $d ~/.ssh/authorized_keys""", user="ubuntu", timeout=300)
    check("update/ssh", out.split() == ["ubuntu", "/run/user/1000"], out)
    check("update/power-off", vm.power_off() is not None)


def used_mb(vm):
    vm.sh("sync; echo 3 > /proc/sys/vm/drop_caches; sleep 2")
    return int(vm.sh("awk '/MemTotal/ { t = $2 } /MemAvailable/ { print int((t - $2) / 1024) }' /proc/meminfo; ")[1])


# 앱의 터미널에서 되는가: 사용자의 systemd 와 버스, 소리. 데스크탑이 없어도 ssh 로 로그인한 것과 같아야 한다
LOGIN = """echo "$XDG_RUNTIME_DIR $DBUS_SESSION_BUS_ADDRESS ${WAYLAND_DISPLAY:-none}"
for i in $(seq 60); do systemctl --user show -P Version > /dev/null 2>&1 && pactl info > /dev/null 2>&1 && break; sleep 5; done
systemctl --user show -P Version > /dev/null && echo systemd; LC_ALL=C pactl info | grep -c '^Server Name'"""
LOGGED_IN = ["/run/user/1000", "unix:path=/run/user/1000/bus", "none", "systemd", "1"]


class Terminal:
    """열어 둔 터미널 하나. 물을 것을 파일로 받아 그 안에서 돌린다"""

    def __init__(self, vm):
        self.vm = vm
        vm.sh("rm -f /tmp/ask /tmp/answer")
        loop = "until [ -e /tmp/close ]; do if [ -e /tmp/ask ]; then . /tmp/ask > /tmp/answer.new 2>&1; rm /tmp/ask; mv /tmp/answer.new /tmp/answer; fi; sleep 1; done; rm /tmp/close"
        self.thread = threading.Thread(target=lambda: vm.sh(loop, user="ubuntu", timeout=20000, how="pty"), daemon=True)
        self.thread.start()

    def ask(self, script):
        self.vm.sh(f"cat > /tmp/ask.new <<'EOF'\n{script}\nEOF\nmv /tmp/ask.new /tmp/ask", user="ubuntu")
        return self.vm.sh("until [ -e /tmp/answer ]; do sleep 1; done; cat /tmp/answer; rm /tmp/answer", user="ubuntu", timeout=1200)[1]

    def close(self):
        self.vm.sh(": > /tmp/close", user="ubuntu")
        self.thread.join(60)


def wallet_ok(vm):
    """처음 쓰는 프로그램이 지갑을 열 때 KDE 가 묻지 않고, 맡긴 것이 다시 나온다. 창이 뜨면 답할 사람이 없어 시간이 지난다"""
    code, out = vm.sh("""export XDG_RUNTIME_DIR=/run/user/1000
        w() { systemd-run --user --quiet --pipe --wait busctl --user --timeout=600 call org.kde.kwalletd6 /modules/kwalletd6 org.kde.KWallet "$@"; }
        n=$(w open sxs kdewallet 0 test | cut -d' ' -f2); w writePassword issss $n Passwords key precious test
        n=$(w open sxs kdewallet 0 test | cut -d' ' -f2); w readPassword isss $n Passwords key test""", user="ubuntu", timeout=3000)
    check("desktop/wallet-does-not-ask", out == 'i 0\ns "precious"', out)
    # 지갑이나 설정이 있는 홈은 그대로 둔다. 빈 홈에만 놓는다
    code, out = vm.sh("""for had in nothing config wallet; do
        h=$(mktemp -d); mkdir -p $h/.config $h/.local/share/kwalletd
        case $had in config) echo mine > $h/.config/kwalletrc ;; wallet) echo mine > $h/.local/share/kwalletd/other.kwl ;; esac
        HOME=$h /run/pocketop/bin/pocketop-desktop wallet; echo $had $? $(cd $h; find . -type f | sort); rm -r $h; done""", user="ubuntu")
    w = "./.local/share/kwalletd/"
    check("desktop/wallet-leaves-what-is-there", out.splitlines() == [f"nothing 0 {w}kdewallet.kwl {w}kdewallet.salt", "config 0 ./.config/kwalletrc", f"wallet 0 {w}other.kwl"], out)


def stage_desktop():
    """full 이 남긴 디스크로 데스크탑을 켜고, 끄고, 전원을 끊는다. 디스크의 사본에서 한다"""
    d = [f"{WORK}/desktop-{n}" for n in ("system.img", "home.img")]
    for path, name in zip(d, ("system.img", "home.img")):
        subprocess.run(["cp", "--sparse=always", f"{DONE}/{name}", path], check=True)
    # lavapipe 는 CPU 장치라 Zink 이 거절한다. 이 변수는 그 검사만 푼다. 폰에서는 필요 없다 (vm/venus/test/guest-init.sh)
    session = "mkdir -p /run/systemd/system/pocketop-desktop.service.d; printf '[Service]\\nEnvironment=D3D_ALWAYS_SOFTWARE=1\\n' > /run/systemd/system/pocketop-desktop.service.d/test.conf; mkdir -p /run/systemd/system/pocketop-desktop-ready.service.d; printf '[Service]\\nEnvironment=POCKETOP_DESKTOP_WAIT=900\\n' > /run/systemd/system/pocketop-desktop-ready.service.d/test.conf; mkdir -p /run/systemd/system/pocketop-desktop-watch.service.d; printf '[Service]\\nEnvironment=POCKETOP_DESKTOP_WAIT=300\\n' > /run/systemd/system/pocketop-desktop-watch.service.d/test.conf; systemctl daemon-reload"
    up = of("desktop", state="up")

    def session_parts(vm, label):
        """vm/session 의 소리, 클립보드, 한글이 떠 있는가. active 라는 답만으로는 모른다: 죽고 다시 뜨기를 되풀이해도 그렇게 보인다"""
        units = "pocketop-sound pocketop-clip pipewire pipewire-pulse wireplumber"
        sample = f"for n in {units}; do echo $n $(systemctl --user show -P ActiveState -P MainPID $n); done"
        code, out = vm.sh(f"""export XDG_RUNTIME_DIR=/run/user/1000
            for i in $(seq 60); do ! systemctl --user is-active {units} | grep -qvx active && pactl list short sinks | grep -qw pocketop && [ -S $XDG_RUNTIME_DIR/pocketop-clip.sock ] && break; sleep 5; done
            a=$({sample}); sleep 20; b=$({sample}); echo "$b"; [ "$a" = "$b" ] && echo steady""", user="ubuntu", timeout=900)
        rows = [line.split() for line in out.splitlines()]
        check(f"desktop/{label}-session-units", out.endswith("steady") and len(rows) == 6 and all("active" in r and "0" not in r for r in rows[:5]),
              (out, "" if out.endswith("steady") else vm.sh("journalctl -b --no-pager | grep -E 'pocketop-(sound|clip)|pipewire|wireplumber' | tail -30")[1]))
        code, out = vm.sh("export XDG_RUNTIME_DIR=/run/user/1000; cd $XDG_RUNTIME_DIR; for s in sound mic clip; do [ -S pocketop-$s.sock ] && echo $s; done; "
                          "pactl list short sinks | grep -ow pocketop | head -1; pactl list short sources | grep -ow pocketop_mic | head -1", user="ubuntu")
        check(f"desktop/{label}-sound-and-clipboard-are-open", out.split() == ["sound", "mic", "clip", "pocketop", "pocketop_mic"], out)
        info(f"desktop/{label}-sound", vm.sh("export XDG_RUNTIME_DIR=/run/user/1000; pactl get-default-sink; pactl get-sink-mute @DEFAULT_SINK@; pactl get-sink-volume @DEFAULT_SINK@", user="ubuntu")[1].replace("\n", " "))
        # 한글: 유닛이 아니라 KWin 이 띄우는 입력기다
        code, out = vm.sh("for i in $(seq 24); do p=$(pgrep -u ubuntu -x pocketop-ime) && break; sleep 5; done; for q in $p; do ps -o comm= -p $(ps -o ppid= -p $q); done; "
                          "grep -oaz 'SKIPS_INPUT_METHOD=.*' /proc/$(pgrep -x kwin_wayland | head -1)/environ | tr -d '\\0'")
        check(f"desktop/{label}-kwin-runs-our-input-method", "kwin_wayland" in out and "Pocketop keyboard" in out, out)

    # 영상을 폰의 칩으로 푸는 설정 (vm/session/video). 앱처럼 세션을 켜기 직전에 부른다
    video = "/run/pocketop/bin/pocketop-video"
    with_video = "for p in $(pgrep -u ubuntu); do { tr '\\0' '\\n' < /proc/$p/environ; } 2>/dev/null | grep -qE '^(LIBVA|TERMUX_VA)_' && ps -o comm= -p $p; done; ls -d /run/pocketop/video.conf /run/pocketop/video/*.so 2>/dev/null; echo end"

    def start(vm, label):
        vm.events.clear()
        check(f"desktop/{label}-start", vm.sh("systemctl start --no-block pocketop-desktop.service")[0] == 0)
        e = vm.wait(up, 3000)
        if not check(f"desktop/{label}-up", e, e or vm.sh("journalctl -b --no-pager | tail -60")[1]):
            return False
        # 화면을 찍은 것만으로는 모른다: 검은 바탕에 커서뿐일 수 있다. up 이라고 했으면 곧 그려져 있어야 한다
        colours, panel, began, drawn = 0, 0, time.time(), 0
        while (colours < 50 or panel < 0.25) and time.time() < began + 900:
            time.sleep(10)
            if vm.shoot(f"desktop-{label}"):
                colours, panel = vm.look(f"desktop-{label}")
                drawn = drawn or (colours >= 50 and time.time() - began)
        why = "" if colours >= 50 and panel >= 0.25 else vm.sh("journalctl -b --no-pager | grep -iE 'plasmashell|kwin' | tail -30")[1]
        check(f"desktop/{label}-picture", colours >= 50, f"색 {colours}가지, up 뒤 {drawn:.0f}초" + why)
        check(f"desktop/{label}-panel", panel >= 0.25, f"패널 자리의 한 색 {panel:.0%}, up 뒤 {time.time() - began:.0f}초" + why)
        return True

    vm = boot("desktop", d, screen="1280x800@60")
    vm.wait(of("install", state="done"), 900)
    vm.sh(session)
    # 유닛이 스크립트를 부르지도 못했다: 켜기의 답은 0 이지만 앱이 안다. 기다림 없이 헛돌지 않는다
    vm.sh("mv /run/pocketop/session.conf /run/; systemctl start --no-block pocketop-desktop.service; sleep 12")
    code, out = vm.sh("systemctl show -P NRestarts pocketop-desktop.service; systemctl stop pocketop-desktop.service; systemctl reset-failed; mv /run/session.conf /run/pocketop/")
    told = vm.last.get("desktop", {})
    check("desktop/no-unit-is-told", told.get("error") == "unit" and int(out.split()[0]) < 10, (told, out))
    code, out = vm.sh(LOGIN, user="ubuntu", how="pty", timeout=900)
    check("desktop/terminal-before-the-desktop", out.split() == LOGGED_IN, out)
    before = used_mb(vm)
    terminal = Terminal(vm)
    code, out = vm.sh(f"{video} h264 av1")
    check("desktop/video-on", code == 0 and out == "h264 av1", out)
    if start(vm, "first"):
        info("desktop/memory", f"켜기 전 {before}MB, 켠 뒤 {used_mb(vm)}MB, 게스트의 RAM {vm.sh('free -m')[1]}")
        # 에뮬레이션에서는 KWin 이 첫 장을 그리는 데만 1분이 넘어, KDE 가 유닛에 둔 90초를 넘기는 것이 있다. 시간이 모자란 사용자 유닛은 적기만 한다
        code, out = vm.sh("systemctl --failed --no-legend --plain; u='systemctl --user --machine=ubuntu@'; for n in $($u --failed --no-legend --plain | cut -d' ' -f1); do echo $n $($u show -P Result $n); done")
        late = [line for line in out.splitlines() if line.endswith(" timeout")]
        bad = [line for line in out.splitlines() if line not in late]
        if late:
            info("desktop/too-slow-here", ", ".join(late))
        check("desktop/no-failed-units", not bad, (bad, vm.sh("journalctl -b -p warning --no-pager | tail -40")[1] if bad else ""))
        session_parts(vm, "first")
        wallet_ok(vm)
        code, out = vm.sh(f"{video}; {with_video}")   # 떠 있는 동안 끄라고 해도 뜰 때의 것을 답하고 아무것도 바꾸지 않는다
        check("desktop/programs-know-the-video-driver", out.startswith("h264 av1\n") and {"plasmashell", "/run/pocketop/video.conf", "/run/pocketop/video/pocketop_drv_video.so"} <= set(out.split("\n")), out)
        out = terminal.ask(LOGIN)
        check("desktop/terminal-with-the-desktop", out.split() == LOGGED_IN, out)
        vm.shoot("desktop-settled")   # 첫 장의 소리 아이콘은 잠시 음소거로 보인다 (F-196)
        code, out = vm.sh(KDE)
        info("desktop/processes", re.sub(r"\s+", " ", out))
        code, out = vm.sh("pgrep -l 'geoclue|kaccess|ksplash|baloo'")
        check("desktop/hidden-things-do-not-run", out == "", out)
        # 고정 아이콘은 깔린 프로그램뿐이다
        code, out = vm.sh("sleep 20; grep -h ^launchers= ~/.config/plasma-org.kde.plasma.desktop-appletsrc | cut -d= -f2 | tr , '\\n'; ls /usr/share/applications | grep -cxE 'org.kde.(konsole|dolphin).desktop|systemsettings.desktop'", user="ubuntu")
        check("desktop/pinned-icons", out.split() == ["preferred://filemanager", "applications:org.kde.konsole.desktop", "applications:systemsettings.desktop", "3"], out)
        # polkit: 데스크탑의 설정이 부르는 길 그대로 시간대를 바꾼다. 암호 창이 필요하면 여기서 거절된다.
        # KDE 의 프로그램처럼 사용자의 systemd 아래에서 부른다: 규칙은 화면의 세션에 이어진 것만 받는다. nobody 와, 화면 밖(터미널)의 ubuntu 는 거절돼야 한다
        zone = "busctl --timeout=120 call org.freedesktop.timedate1 /org/freedesktop/timedate1 org.freedesktop.timedate1 SetTimezone sb {} false 2>&1; readlink /etc/localtime"
        in_desktop = "XDG_RUNTIME_DIR=/run/user/1000 systemd-run --user --quiet --pipe --wait sh -c '{}'"
        code, out = vm.sh(in_desktop.format(zone.format("Asia/Tokyo")), user="ubuntu")
        check("desktop/polkit-lets-the-user", out.endswith("Asia/Tokyo"), out)
        code, out = vm.sh(f"setpriv --reuid=65534 --clear-groups sh -c '{zone.format('Europe/Paris')}'")
        check("desktop/polkit-stops-others", "denied" in out and out.endswith("Asia/Tokyo"), out)
        code, out = vm.sh(zone.format("Europe/Paris"), user="ubuntu")
        check("desktop/polkit-stops-the-user-outside", "denied" in out and out.endswith("Asia/Tokyo"), out)
        info("desktop/polkit", vm.sh("systemctl is-active polkit; pgrep -l polkit")[1].replace("\n", " "))
        # 폰 파일: 붙지 않았을 때는 기다리지 않고 바로 거절된다. 빈 폴더로 보이면 안 된다
        code, out = vm.sh("readlink /sdcard; grep -c 'file:///sdcard' ~/.local/share/user-places.xbel; grep -o '폰 파일' ~/.local/share/user-places.xbel; timeout 10 ls /sdcard/ 2>&1; echo $?", user="ubuntu")
        check("desktop/phone-files-place", out.startswith("mnt/phone\n1\n폰 파일\n") and out.endswith("\n2"), out)
        code, out = vm.sh("for p in $(pgrep -x kwin_wayland); do grep -oE '[^/ ]*libvulkan_[^ ]*' /proc/$p/maps | sort -u; done")
        check("desktop/kwin-uses-our-driver", out.split() == ["libvulkan_virtio.so"], out)
        # 울타리 설정: KWin 에만 걸리고, 어느 프로그램의 환경에도 없다
        code, out = vm.sh("grep -lz '^venus_implicit_fencing=' /proc/[0-9]*/environ 2>/dev/null; echo end")
        check("desktop/fencing-is-in-no-environment", out == "end", out)
        # 앱은 답을 못 들으면 1초마다 켜라고 한다. 떠 있으면 아무 일도 없다
        vm.events.clear()
        old = vm.sh("systemctl show -P MainPID pocketop-desktop.service; for i in 1 2 3 4 5 6 7 8 9 10 11 12; do systemctl start --no-block pocketop-desktop.service; sleep 1; done")[1]
        now = vm.sh("systemctl show -P MainPID pocketop-desktop.service")[1]
        check("desktop/start-again-does-nothing", old == now and not [e for e in vm.events if e["event"] == "desktop"], (old, now, vm.events[-3:]))
        # KWin 이 멎는다(Zink 이 잃은 장치를 치우다 도는 것 대신 STOP): KWin 만 새로 뜨고 세션은 그대로이며, 새 그림이 나온다
        parts = "echo $(pgrep -x kwin_wayland) $(pgrep -x kwin_wayland_wr) $(pgrep -x plasmashell) $(systemctl show -P MainPID pocketop-desktop.service)"
        flips = "sed -n 's/.*\\bflips=\\([0-9]*\\).*/\\1/p' /sys/devices/platform/pocketop-gpu/stats"
        old = vm.sh(parts)[1].split()
        code, out = vm.sh(f"""kill -STOP {old[0]}; for i in $(seq 360); do sleep 5; n=$(pgrep -x kwin_wayland); [ -n "$n" ] && [ "$n" != {old[0]} ] && break; done
            a=$({flips}); for i in $(seq 180); do sleep 5; b=$({flips}); [ "$b" -gt "$a" ] && break; done; echo "$a $b"; journalctl -b -u pocketop-desktop-watch --no-pager -o cat | tail -3""", timeout=3600)
        now = vm.sh(parts)[1].split()
        moved = out.split()[:2]
        check("desktop/hung-kwin-comes-back", len(old) == len(now) == 4 and now[0] != old[0] and (now[1], now[3]) == (old[1], old[3]) and int(moved[1]) > int(moved[0]), (old, now, out))
        # 앱의 렌더러가 죽고 새것이 이어진다 (F-211). 화면을 건드리지 않아도 KWin 이 새 렌더러로 그리고 패널까지 돌아온다. 한 번만 새로 뜨고 세션은 그대로다
        old = vm.sh(parts)[1].split()
        vm.host.kill()
        time.sleep(1)
        vm.start_screen()
        code, out = vm.sh(f"""a=$({flips}); for i in $(seq 180); do sleep 5; b=$({flips}); [ "$b" -gt "$a" ] && break; done; echo "$a $b" """, timeout=1800)
        moved, panel, began = out.split(), 0, time.time()
        while panel < 0.25 and time.time() < began + 900:
            time.sleep(10)
            if vm.shoot("desktop-new-renderer"):
                panel = vm.look("desktop-new-renderer")[1]
        now = vm.sh(parts)[1].split()
        code, out = vm.sh("journalctl -b -u pocketop-desktop-watch --no-pager -o cat | grep -c 'renderer was replaced'")
        check("desktop/new-renderer-gets-a-picture", len(old) == len(now) == 4 and now[0] != old[0] and (now[1], now[3]) == (old[1], old[3]) and len(moved) == 2 and int(moved[1]) > int(moved[0]) and out == "1", (old, now, moved, out))
        check("desktop/new-renderer-panel", panel >= 0.25, f"패널 자리의 한 색 {panel:.0%}, 새 장 뒤 {time.time() - began:.0f}초")
        # 커서의 모션 블러: 진짜 세션의 KWin 이 우리 효과를 찾아 싣고, KWin 만 다시 떠도 켠 채로 있다. 그리는 것은 vm/kwin/test.sh 가 본다
        blur = lambda do: vm.sh(f"/run/pocketop/bin/pocketop-cursor-blur {do}", user="ubuntu")[1]
        said = [blur(do) for do in ("status", "on", "status")]
        check("desktop/cursor-blur", said == ["off", "on", "on"], (said, vm.sh("dpkg-query -W libkwin6; ls /run/pocketop/kwin/kwin/effects/plugins")[1]))
        code, out = vm.sh("old=$(pgrep -x kwin_wayland); kill -KILL $old; for i in $(seq 120); do sleep 5; [ \"$(pgrep -x kwin_wayland)\" != $old ] && [ \"$(/run/pocketop/bin/pocketop-cursor-blur status)\" = on ] && break; done; /run/pocketop/bin/pocketop-cursor-blur status", user="ubuntu", timeout=900)
        check("desktop/cursor-blur-after-kwin-restarts", out == "on", out)
        # 다시 실은 지 2분 안에 또 죽으면 그만둔다. 껐다가 켜면 다시 해 본다
        code, out = vm.sh("pkill -KILL -x kwin_wayland; for i in $(seq 120); do sleep 5; s=$(/run/pocketop/bin/pocketop-cursor-blur status); [ \"$s\" = stopped ] && break; done; echo $s; /run/pocketop/bin/pocketop-cursor-blur on", user="ubuntu", timeout=900)
        said = [blur(do) for do in ("off", "on", "status")]
        check("desktop/cursor-blur-stops", out.split() == ["stopped", "stopped"] and said == ["off", "on", "on"], (out, said))
        said = [blur(do) for do in ("off", "status")]
        check("desktop/cursor-blur-off", said == ["off", "off"] and not vm.sh("ls /run/user/1000/pocketop-cursor-blur 2> /dev/null")[1], said)
        # 검색창은 KWin 과 함께 죽어 유닛이 failed 로 남지만, 단축키를 누르면 KDE 가 다시 띄운다 (F-218)
        code, out = vm.sh("""export XDG_RUNTIME_DIR=/run/user/1000
            for i in $(seq 60); do busctl --user call org.kde.kglobalaccel /component/org_kde_krunner_desktop org.kde.kglobalaccel.Component invokeShortcut s _launch && break; sleep 5; done
            for i in $(seq 60); do [ "$(systemctl --user show -P ActiveState plasma-krunner)" = active ] && break; sleep 5; done; pgrep -x krunner | wc -l""", user="ubuntu", timeout=900)
        check("desktop/search-after-kwin-restarts", out.split("\n")[-1] == "1", out)
        # 세션이 갑자기 죽는다: 앱에 알리고, 남은 것을 내린 뒤 스스로 다시 뜬다. KWin 이 둘이 되지 않는다
        vm.events.clear()
        old = vm.sh("pgrep -x kwin_wayland; kill -KILL $(systemctl show -P MainPID pocketop-desktop.service)")[1]
        e = vm.wait(of("desktop", state="failed"), 300)
        check("desktop/dead-session-is-told", e and e.get("error") == "session", e)
        e = vm.wait(up, 3000)
        now = vm.sh("pgrep -x kwin_wayland")[1]
        check("desktop/dead-session-comes-back", e and len(now.split()) == 1 and now != old, (e, old, now))
        session_parts(vm, "after-a-dead-session")
        vm.sh("systemd-run --user --machine=ubuntu@ konsole || true")
        # 터미널을 열어 둔 채 끄면 그 터미널에서는 계속 된다. 닫고 끄면 아래처럼 아무것도 남지 않는다
        vm.sh("systemctl stop pocketop-desktop.service")
        out = terminal.ask(LOGIN)
        check("desktop/terminal-after-the-desktop", out.split() == LOGGED_IN, out)
        code, out = vm.sh(video)
        check("desktop/video-off", code == 0 and out == "", out)
        start(vm, "with-a-terminal-open")
        code, out = vm.sh(with_video)
        check("desktop/video-off-leaves-nothing", out == "end", out)
        out = terminal.ask(LOGIN)
        check("desktop/terminal-with-the-next-desktop", out.split() == LOGGED_IN, out)
        terminal.close()
        began = time.time()
        code, out = vm.sh("time systemctl stop pocketop-desktop.service")
        check("desktop/stop", code == 0 and time.time() - began < 60, out)
        time.sleep(5)
        # 카메라의 데몬은 데스크탑의 것이 아니다: 늘 떠 있다 (vm/session/camera/README.md)
        left = [line for line in vm.sh(KDE)[1].splitlines() if line.split()[-1] != "pocketop-camera"]
        check("desktop/stop-leaves-nothing", not left, left)
        after = used_mb(vm)
        check("desktop/stop-gives-memory-back", after < before + 60, f"{before}MB → {after}MB")
        code, out = vm.sh(zone.format("Europe/Paris"), user="ubuntu")
        check("desktop/polkit-stops-the-user-without-a-desktop", "denied" in out and out.endswith("Asia/Tokyo"), out)
        check("desktop/off-is-told", vm.last["desktop"]["state"] == "off", vm.last["desktop"])
        # 끈 뒤에 새로 연 터미널
        code, out = vm.sh(LOGIN, user="ubuntu", how="pty", timeout=900)
        check("desktop/terminal-without-the-desktop", out.split() == LOGGED_IN, out)
    if start(vm, "again"):
        # 데스크탑이 켜진 채 앱이 끄라고 한다
        vm.sh("echo kept > ~/kept; sync -f ~/kept", user="ubuntu")
        took = vm.power_off(60)
        check("desktop/power-off-while-up", took is not None and took < 30 * float(os.environ.get("SLOW", 1)), f"{took}초")
    else:
        vm.cut()
    # 데스크탑이 켜진 채 전원이 끊긴다
    vm = boot("desktop-cut", d, screen="1280x800@60")
    vm.wait(of("install", state="done"), 900)
    check("desktop/clean-after-power-off", vm.last.get("boot", {}).get("home") == "clean", vm.last.get("boot"))
    vm.sh(session)
    if start(vm, "before-cut"):
        vm.sh("echo precious > ~/fsynced; sync -f ~/fsynced; (while :; do dd if=/dev/urandom of=~/busy bs=1M count=20; done) > /dev/null 2>&1 & sleep 5", user="ubuntu")
    vm.cut()
    # 폰의 램을 스왑으로 쓰는 폰의 모양으로: 메모리도 창도 작다
    build_swap()
    vm = boot("desktop-after-cut", d, screen="1280x800@60", swap=6784)
    vm.wait(of("install", state="done"), 900)
    info("desktop/after-cut", vm.last.get("boot"))
    check("desktop/file-survives-the-cut", vm.sh("cat ~/fsynced ~/kept", user="ubuntu")[1] == "precious\nkept")
    vm.sh(session)
    start(vm, "after-cut")
    check("desktop/swap-on", vm.last.get("swap", {}).get("state") == "on", vm.last.get("swap"))
    vm.power_off(60)


def main():
    global net
    stages = sys.argv[1:] or ["disks", "repair", "source", "system", "installed"]
    os.makedirs(WORK, exist_ok=True)
    upstream = {h: a.split(",") for h, _, a in (x.partition("=") for x in os.environ["UPSTREAM"].split())}
    net = mirror.Mirror("/cache", "192.0.2.2", upstream)
    for s in stages:
        print(f"==== {s}", flush=True)
        began = time.time()
        try:
            name, _, arg = s.partition(":")
            globals()[f"stage_{name}"](*([arg] if arg else []))
        except Stop:
            pass
        info(f"{s}/took", f"{time.time() - began:.0f}초")
    bad = results.count(False)
    print(f"{'SYSTEM PASS' if not bad else 'SYSTEM FAIL'} {len(results) - bad}/{len(results)}")
    sys.exit(bad > 0)


main()
