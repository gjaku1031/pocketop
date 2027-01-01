#!/usr/bin/env python3
"""hog.py: 창 밖의 메모리를 잡을 수 있는 만큼 다 쥐고 있는다 (stdin 이 닫힐 때까지). 드라이버가 그림 자리를 잡는 것과 같은 길이다."""
import fcntl, os, struct, sys
fd = os.open("/dev/dri/renderD128", os.O_RDWR)
def take(size):
    # drm_virtgpu_resource_create_blob: HOST3D, SHAREABLE | CROSS_DEVICE
    try: fcntl.ioctl(fd, 0xc030644a, bytearray(struct.pack("<IIIIQIIQQ", 2, 6, 0, 0, size, 0, 0, 0, 0))); return True
    except OSError: return False
held = 0
for size in (1 << 20, 64 << 10, 4 << 10):
    while take(size): held += size
print("HELD", held, flush=True)
sys.stdin.read()
