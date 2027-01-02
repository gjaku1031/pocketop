"""inside.sh 가 열어 볼 파일들을 지금 폴더에 만든다. RAR 을 만드는 자유 프로그램이 없어 압축하지 않는 꼴로 직접 적는다"""
import binascii
import io
import struct
import tarfile
import zipfile

from PIL import Image, ImageDraw

DATA, NAME = b"hello\n", b"hello.txt"


def crc(data):
    return binascii.crc32(data) & 0xFFFFFFFF


def rar4():
    def block(kind, flags, body):
        head = struct.pack("<BHH", kind, flags, 7 + len(body)) + body
        return struct.pack("<H", crc(head) & 0xFFFF) + head
    entry = struct.pack("<IIBIIBBHI", len(DATA), len(DATA), 3, crc(DATA), 0x5A210000, 20, 0x30, len(NAME), 0o100644) + NAME
    return b"Rar!\x1a\x07\x00" + block(0x73, 0, bytes(6)) + block(0x74, 0x8000, entry) + DATA + block(0x7B, 0x4000, b"")


def rar5():
    def block(*fields):
        body = b"".join(f if isinstance(f, bytes) else bytes([f]) for f in fields)   # 128 보다 작은 수는 vint 로도 한 바이트다
        head = bytes([len(body)]) + body
        return struct.pack("<I", crc(head)) + head
    # 종류, 표시, (뒤에 오는 데이터의 크기), 나머지. 파일: 표시 4 = CRC 가 있음, 크기, 권한, CRC, 압축 0(그대로), 만든 곳 1(유닉스), 이름
    return (b"Rar!\x1a\x07\x01\x00" + block(1, 0, 0) + block(2, 2, len(DATA), 4, len(DATA), b"\xa4\x83\x02", struct.pack("<I", crc(DATA)), 0, 1, len(NAME), NAME)
            + DATA + block(5, 0, 0))


open("s4.rar", "wb").write(rar4())
open("s5.rar", "wb").write(rar5())
with zipfile.ZipFile("s.zip", "w") as z:
    z.writestr(NAME.decode(), DATA)
with tarfile.open("s.tar.bz2", "w:bz2") as t:
    info = tarfile.TarInfo(NAME.decode())
    info.size = len(DATA)
    t.addfile(info, io.BytesIO(DATA))
image = Image.new("RGB", (400, 300), "#2080d0")
ImageDraw.Draw(image).ellipse((100, 50, 300, 250), fill="#ffcc00")
for kind in ("png", "webp", "tiff"):
    image.save(f"s.{kind}")
