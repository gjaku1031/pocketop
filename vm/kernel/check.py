#!/usr/bin/env python3
"""지은 커널(Image)을 열어, 폰에서 겪은 문제를 막는 것들이 정말 들어 있는지 본다. 짓는 트리는 보지 않는다.

1. 커널에 든 설정(IKCONFIG)이 pocketop.fragment 의 모든 줄과 같은가
2. CONFIG_ARM64_HAFT 가 꺼졌는가. 켜진 커널은 일부 폰을 통째로 멈춘다. 6.12 에는 이 설정이 없지만 줄기를 올리면 생긴다
3. 장치에 0 을 쓰는 기계어가 wzr 를 쓰지 않는가 (패치 0002). S26 에서는 그 0 이 다른 값으로 도착한다

usage: vm/kernel/check.py <Image 와 System.map 이 있는 폴더>
       vm/kernel/check.py --selftest <같은 폴더>     일부러 망가뜨린 사본에서 실패하는지
"""
import os
import re
import struct
import sys
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
# 장치에 상수 0 을 쓰는 함수들: virtio 의 기능 고르기(위아래 32비트)와 장치 되돌리기
MMIO_ZERO = ("vp_modern_get_features", "vp_modern_get_driver_features", "vp_modern_set_features", "vm_reset")


def embedded_config(image):
    at = image.find(b"IKCFG_ST")
    if at < 0:
        return None
    return zlib.decompressobj(zlib.MAX_WBITS | 16).decompress(image[at + 8:]).decode()


def config_errors(config, fragment):
    have = set(config.splitlines())
    on = {l.split("=")[0] for l in have if l.startswith("CONFIG_")}
    bad = []
    for line in fragment.splitlines():
        off = re.fullmatch(r"# (CONFIG_\w+) is not set", line)
        if off and off[1] in on:
            bad.append(f"꺼지지 않았다: {off[1]}")
        elif line.startswith("CONFIG_") and line not in have:
            bad.append(f"설정이 다르다: {line}")
    if "CONFIG_ARM64_HAFT" in on:
        bad.append("CONFIG_ARM64_HAFT 가 켜졌다")
    return bad


def functions(system_map):
    """이름 → (Image 안의 자리, 길이)"""
    syms = sorted((int(a, 16), name) for a, _, name in (l.split() for l in system_map.splitlines()))
    text = next(a for a, name in syms if name == "_text")
    out = {}
    for i, (addr, name) in enumerate(syms):
        if name in MMIO_ZERO:
            out[name] = (addr - text, next(a for a, _ in syms[i:] if a > addr) - addr)
    return out


def stores(image, at, size):
    """함수 안의 str·strb·strh 와 stur 들: (자리, 쓰는 레지스터, 주소 레지스터)"""
    for pc in range(at, at + size, 4):
        op, = struct.unpack_from("<I", image, pc)
        unsigned, unscaled = op & 0x3FC00000 == 0x39000000, op & 0x3FE00C00 == 0x38000000
        if unsigned or unscaled:
            yield pc, op & 31, op >> 5 & 31


def mmio_errors(image, funcs):
    bad = []
    for name in MMIO_ZERO:
        if name not in funcs:
            bad.append(f"System.map 에 {name} 이 없다")
            continue
        found = [(pc, rt) for pc, rt, rn in stores(image, *funcs[name]) if rn != 31]  # 31 = 스택
        if not found:
            bad.append(f"{name} 에서 장치에 쓰는 명령을 찾지 못했다")
        bad += [f"{name}+{pc - funcs[name][0]:#x}: 장치에 0 을 wzr 로 쓴다" for pc, rt in found if rt == 31]
    return bad


def check(image, system_map, fragment):
    banner = re.search(rb"Linux version (\S+) ", image)
    config = embedded_config(image)
    if not banner or not config:
        return ["Image 에서 판이나 설정을 읽지 못했다"]
    return config_errors(config, fragment) + mmio_errors(image, functions(system_map))


def selftest(image, system_map, fragment):
    funcs = functions(system_map)
    # 검사하는 쓰기를 모두 wzr 로 바꾼 사본: 상류의 헤더로 지은 것과 같은 꼴
    broken = bytearray(image)
    for name, where in funcs.items():
        for pc, _, rn in stores(image, *where):
            if rn != 31:
                struct.pack_into("<I", broken, pc, struct.unpack_from("<I", image, pc)[0] | 31)
    config = embedded_config(image)
    cases = {
        "그대로": (check(image, system_map, fragment), 0),
        "wzr": (mmio_errors(broken, funcs), len(MMIO_ZERO)),
        "HAFT": (config_errors(config + "CONFIG_ARM64_HAFT=y\n", ""), 1),
        "빠진 설정": (config_errors(config.replace("CONFIG_9P_FS=y\n", ""), "CONFIG_9P_FS=y"), 1),
        "켜진 설정": (config_errors(config, "# CONFIG_9P_FS is not set"), 1),
    }
    for name, (bad, least) in cases.items():
        if len(bad) < least or (not least and bad):
            sys.exit(f"selftest: {name}: {bad}")
    print("check.py selftest 통과")


def main():
    args = sys.argv[1:]
    test = args[:1] == ["--selftest"]
    if len(args) != 1 + test:
        sys.exit(__doc__)
    read = lambda name: open(os.path.join(args[-1], name), "rb").read()
    image, system_map = read("Image"), read("System.map").decode()
    fragment = open(os.path.join(HERE, "pocketop.fragment"), encoding="utf-8").read()
    if test:
        return selftest(image, system_map, fragment)
    bad = check(image, system_map, fragment)
    if bad:
        sys.exit("커널 검사 실패:\n  " + "\n  ".join(bad))
    lines = len(re.findall(r"^(?:CONFIG_|# CONFIG_)", fragment, re.M))
    print(f"커널 검사 통과: 설정 {lines}줄, HAFT 꺼짐, 장치에 0 을 쓰는 함수 {len(MMIO_ZERO)}개")


if __name__ == "__main__":
    main()
