#!/usr/bin/env python3
"""공유 창(패치 0001)을 QEMU 에서 본다: 할당기가 창을 건드리지 않는지, 틀린 자리를 거절하는지.

crosvm 의 자리를 흉내 낸다: RAM 은 0x80000000 부터, 커널은 그 처음, initrd 는 커널 뒤 16MB 정렬, 장치 표는 RAM 끝 2MB.
QEMU 의 virt 기계는 RAM 이 0x40000000 에서 시작하므로 앞 1GB 를 더 주고 장치 표의 memory 를 고쳐, 게스트에게는
0x80000000 부터만 보인다.
"""
import os
import re
import struct
import subprocess
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
IMAGE = os.path.join(HERE, "..", "out", "Image")
WORK, INITRD = sys.argv[1], sys.argv[2]
QEMU_RAM, RAM, MB, GO = 0x40000000, 0x80000000, 1 << 20, 0x600DF00D
failed = 0


def check(name, ok, detail=""):
    global failed
    failed += not ok
    print(f"PT|{name}|{'PASS' if ok else 'FAIL'}|{detail}", flush=True)


def run(*cmd):
    subprocess.run(cmd, check=True, capture_output=True)


class VM:
    def __init__(self, name, ram, win, cpus, arg=None, swap=0):
        self.name, self.size = name, win * MB
        self.start = RAM + (ram - 2 - win) * MB
        self.dir = f"{WORK}/{name}"
        os.makedirs(self.dir)
        self.memfile = f"/dev/shm/{name}.ram"
        total = RAM - QEMU_RAM + ram * MB
        with open(self.memfile, "wb") as f:
            f.truncate(total)
        self.window = np.memmap(self.memfile, dtype=np.uint8, mode="r+")[self.start - QEMU_RAM:][:self.size]
        self.seal = np.random.default_rng(ram + cpus).integers(0, 256, self.size, dtype=np.uint8)  # 아무도 안 썼는지 볼 무늬
        self.window[:] = self.seal
        if arg is None:
            arg = f"pocketop_window={self.start:#x},{self.size:#x}" + (f",{swap * MB:#x}" if swap else "")
        cmdline = f"panic=-1 {arg} arm64.nompam earlycon keep_bootcon console=ttyAMA0 ignore_loglevel"

        with open(IMAGE, "rb") as f:
            header = f.read(64)
        text_offset, image_size = struct.unpack_from("<QQ", header, 8)
        assert header[56:60] == b"ARM\x64" and text_offset == 0
        initrd_at = (RAM + max(image_size, os.path.getsize(IMAGE)) + 16 * MB - 1) & ~(16 * MB - 1)
        fdt_at = RAM + (ram - 2) * MB
        machine = "virt,gic-version=3,its=off,memory-backend=ram"
        base = ["-cpu", "max,pauth-impdef=on", "-accel", "tcg,thread=multi", "-smp", str(cpus), "-m", f"{total // MB}M",
                "-object", f"memory-backend-file,id=ram,mem-path={self.memfile},size={total},share=on",
                "-display", "none", "-monitor", "none", "-nodefaults", "-no-reboot", "-serial", f"file:{self.dir}/console"]
        dtb, stub, stub_at = f"{self.dir}/dtb", f"{self.dir}/boot", QEMU_RAM + 64 * MB
        run("qemu-system-aarch64", "-M", f"{machine},dumpdtb={dtb}", *base)
        cells = lambda v: [f"{v >> 32:#x}", f"{v & 0xffffffff:#x}"]
        run("fdtput", "-tx", dtb, "/memory@40000000", "reg", *cells(RAM), *cells(ram * MB))
        run("fdtput", "-ts", dtb, "/chosen", "bootargs", cmdline)
        run("fdtput", "-tx", dtb, "/chosen", "linux,initrd-start", *cells(initrd_at))
        run("fdtput", "-tx", dtb, "/chosen", "linux,initrd-end", *cells(initrd_at + os.path.getsize(INITRD)))
        run("gcc", "-c", f"-DFDT={fdt_at:#x}", f"-DKERNEL={RAM:#x}", "-o", f"{stub}.o", f"{HERE}/boot.S")
        run("objcopy", "-O", "binary", f"{stub}.o", f"{stub}.bin")
        load = lambda path, at: ["-device", f"loader,file={path},addr={at:#x},force-raw=on"]
        with open(f"{self.dir}/qemu.log", "wb") as log:
            self.proc = subprocess.Popen(
                ["qemu-system-aarch64", "-M", machine, *base, *load(IMAGE, RAM), *load(INITRD, initrd_at), *load(dtb, fdt_at),
                 *load(f"{stub}.bin", stub_at), "-device", f"loader,addr={stub_at:#x},cpu-num=0"], stdout=log, stderr=log)

    def text(self):
        try:
            with open(f"{self.dir}/console", errors="replace") as f:
                return f.read()
        except FileNotFoundError:
            return ""

    def wait(self, text, secs=300):
        end = time.time() + secs
        while text not in self.text() and self.proc.poll() is None and time.time() < end:
            time.sleep(0.1)
        return text in self.text()

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.proc.kill()
        self.proc.wait()
        os.unlink(self.memfile)


def window(ram, win, cpus, swap=0):
    """swap: 창의 끝에서 스왑 자리로 떼는 MB. 창은 그만큼 작게 보이고, 뗀 자리도 아무도 쓰지 않는다"""
    shown = (win - swap) * MB
    with VM(f"{ram}-{win}{f'-swap{swap}' if swap else ''}-{cpus}cpu", ram, win, cpus, swap=swap) as vm:
        ok = vm.wait("T|ready")
        check(f"{vm.name}/ready", ok and f"T|window|{vm.start:#x},{shown:#x}|open" in vm.text() and "T|mmap|ok" in vm.text(),
              "" if ok else vm.text()[-1500:])
        if not ok:
            return
        room = re.findall(r"T\|room\|(-?\d+)\|(\d+)", vm.text()) or [("?", "?")]
        check(f"{vm.name}/untouched", "T|hog|0" in vm.text() and np.array_equal(vm.window, vm.seal),
              "부팅과 메모리를 다 쓰는 일 뒤에. 메모리 부족까지 남은 것 %s KB, CPU 묶음에 든 것 %s KB" % room[0])
        words = vm.window[:shown].view(np.uint32)
        words[0] = GO
        vm.wait("T|done")
        want = np.arange(len(words), dtype=np.uint32) * np.uint32(0x9E3779B1)
        check(f"{vm.name}/filled", np.array_equal(words, want), "게스트가 쓴 것을 호스트가 그대로 읽음")
        if swap:
            check(f"{vm.name}/swap-area-untouched", np.array_equal(vm.window[shown:], vm.seal[shown:]))
        warn = re.findall(r".*(?:WARNING:|BUG:|Oops|Call trace|Unable to handle).*", vm.text())
        check(f"{vm.name}/no-warnings", not warn, warn[:3] or "")


def control():
    """창을 알리지 않으면 같은 일이 그 자리를 더럽혀야 한다. 아니면 untouched 시험이 헛것이다."""
    with VM("no-window", 512, 64, 2, arg="") as vm:
        done = vm.wait("T|done")
        dirty = int((vm.window != vm.seal).sum())
        check("no-window/dirty", done and "|none" in vm.text() and dirty > vm.size // 2, f"{vm.size} 바이트 가운데 {dirty}")


def rejects():
    end = RAM + 512 * MB
    for name, arg, why in (
            ("outside", f"{end:#x},0x4000000", "outside RAM"),
            ("past-end", f"{end - 32 * MB:#x},0x4000000", "outside RAM"),
            ("below", "0x7c000000,0x4000000", "outside RAM"),
            ("unaligned", f"{end - 66 * MB + 4096:#x},0x4000000", "not 2MB aligned"),
            ("bad-size", f"{end - 66 * MB:#x},0x3fff000", "not 2MB aligned"),
            ("over-fdt", f"{end - 64 * MB:#x},0x4000000", "overlaps"),
            ("over-kernel", "0x80000000,0x4000000", "overlaps"),
            ("overflow", "0xffffffffffe00000,0x4000000", "overflow"),
            ("zero", f"{end - 66 * MB:#x},0", "size is zero"),
            ("malformed", f"{end - 66 * MB:#x}", "malformed"),
            ("swap-malformed", f"{end - 66 * MB:#x},0x4000000,", "malformed"),
            ("swap-unaligned", f"{end - 66 * MB:#x},0x4000000,0x1000", "bad swap area"),
            ("swap-whole", f"{end - 66 * MB:#x},0x4000000,0x4000000", "bad swap area")):
        with VM(f"reject-{name}", 512, 64, 1, arg=f"pocketop_window={arg}") as vm:
            done = vm.wait("T|done")
            line = re.findall(r"pocketop_window: (REJECTED .*)", vm.text())
            check(f"{vm.name}", done and "|none" in vm.text() and line and why in line[0], line[:1])


for args in ((512, 64, 1), (1024, 256, 4), (2048, 512, 4), (2048, 640, 4, 2)):
    window(*args)
control()
rejects()
sys.exit(bool(failed))
