#!/usr/bin/env python3
"""폰의 무선 디버깅(adbd) 포트 찾기. tools/dev/adb-env.sh 가 부른다.

usage: adb-probe.py <주소> [첫 포트 32768] [끝 포트 60999]   → adbd 가 답한 포트를 한 줄에 하나씩

기본 범위는 안드로이드의 임시 포트 범위다. 열렸는지만 보지 않고 adb 의 첫 인사를 보내 답한 포트만 낸다:
폰의 VPN 앱이 모든 연결을 받아 주면 어느 포트나 열려 보인다. adbd 는 페어링하지 않은 컴퓨터에도 답한다.
환경 변수: ADB_PROBE_PARALLEL (동시에 여는 수, 기본 800), ADB_PROBE_WAIT (답을 기다리는 초, 기본 1.5).
"""
import asyncio
import os
import struct
import sys

FIRST, LAST = 32768, 60999
# 2만 8천 포트에 10초 안쪽. 못 찾으면 기다림을 두 배로 한 번 더
PARALLEL = int(os.environ.get("ADB_PROBE_PARALLEL") or 800)
WAIT = float(os.environ.get("ADB_PROBE_WAIT") or 1.5)
ANSWERS = (b"STLS", b"CNXN", b"AUTH")


def packet(cmd, arg0, arg1, data):
    c = struct.unpack("<I", cmd)[0]
    return struct.pack("<6I", c, arg0, arg1, len(data), sum(data) & 0xFFFFFFFF, c ^ 0xFFFFFFFF) + data


HELLO = packet(b"CNXN", 0x01000001, 256 * 1024, b"host::\0")


async def probe(ip, port, gate, wait):
    async with gate:
        try:
            r, w = await asyncio.wait_for(asyncio.open_connection(ip, port), wait)
        except (OSError, asyncio.TimeoutError):
            return None
        try:
            # 이 컴퓨터(127.0.0.1)를 훑으면 커널이 고른 출발 포트가 닫힌 그 포트와 같아져 자기와 이어질 때가 있다: 보낸 CNXN 이 답으로 온다
            if w.get_extra_info("sockname") == w.get_extra_info("peername"):
                return None
            w.write(HELLO)
            await w.drain()
            head = await asyncio.wait_for(r.readexactly(24), wait)
            return port if head[:4] in ANSWERS else None
        except (OSError, asyncio.TimeoutError, asyncio.IncompleteReadError):
            return None
        finally:
            w.close()


async def scan(ip, first, last, wait):
    gate = asyncio.Semaphore(PARALLEL)
    found = await asyncio.gather(*(probe(ip, p, gate, wait) for p in range(first, last + 1)))
    return [p for p in found if p]


def main(argv):
    if len(argv) < 2:
        print(__doc__.strip().splitlines()[2], file=sys.stderr)
        return 2
    first = int(argv[2]) if len(argv) > 2 else FIRST
    last = int(argv[3]) if len(argv) > 3 else LAST
    found = asyncio.run(scan(argv[1], first, last, WAIT)) or asyncio.run(scan(argv[1], first, last, WAIT * 2))
    for p in found:
        print(p)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
