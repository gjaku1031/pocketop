"""표시 파일을 둔 폴더를 9P 로 내는 작은 서버. 폰의 파일이 엉뚱한 때에 붙었을 때 지워지는지 보는 시험에 쓴다: 지우라고 하면 정말 지운다.
앱의 서버가 아니다(그것은 test.sh). 게스트에서는 force9p 가 기다린다.

    server = MarkerServer(folder)       # 폴더에 표시 파일을 만든다
    server.connect(cid)                 # 게스트가 들을 때까지 다시 건다. 뒤에서 돈다
    server.intact()                     # 표시 파일이 모두 그대로인가
    server.removed                      # 게스트가 지우라고 한 이름들
"""
import os
import socket
import struct
import threading
import time

NAMES = [f"DCIM/IMG_{i:03d}.jpg" for i in range(20)] + ["Download/a.pdf", "note.txt"]
LERROR, STATFS, LOPEN, GETATTR, READDIR, VERSION, ATTACH, FLUSH, WALK, READ, CLUNK, UNLINKAT = 6, 8, 12, 24, 40, 100, 104, 108, 110, 116, 120, 76


def text(b, at):
    n = struct.unpack_from("<H", b, at)[0]
    return os.fsdecode(b[at + 2:at + 2 + n]), at + 2 + n


def qid(path):
    s = os.lstat(path)
    return struct.pack("<BIQ", 0x80 if os.path.isdir(path) else 0, 1, s.st_ino)


class MarkerServer:
    def __init__(self, folder):
        self.top, self.removed, self.mounted, self.fids = os.path.realpath(folder), [], threading.Event(), {}
        for n in NAMES:
            os.makedirs(os.path.dirname(f"{self.top}/{n}"), exist_ok=True)
            with open(f"{self.top}/{n}", "w") as f:
                f.write(f"marker {n}\n")

    def intact(self):
        try:
            return not self.removed and all(open(f"{self.top}/{n}").read() == f"marker {n}\n" for n in NAMES)
        except OSError:
            return False

    def connect(self, cid, port=7105, timeout=600):
        threading.Thread(target=self._run, args=(cid, port, time.time() + timeout), daemon=True).start()

    def _run(self, cid, port, end):
        while time.time() < end:
            s = socket.socket(socket.AF_VSOCK, socket.SOCK_STREAM)
            try:
                s.connect((cid, port))
                break
            except OSError:
                s.close()
                time.sleep(0.1)
        else:
            return
        try:
            while True:
                head = self._exactly(s, 7)
                size, kind, tag = struct.unpack("<IBH", head)
                body = self._exactly(s, size - 7)
                try:
                    reply = self._answer(kind, body)
                    kind += 1
                except OSError as e:
                    kind, reply = LERROR + 1, struct.pack("<I", e.errno or 5)
                s.sendall(struct.pack("<IBH", 7 + len(reply), kind, tag) + reply)
        except (EOFError, OSError):
            s.close()

    @staticmethod
    def _exactly(s, n):
        b = b""
        while len(b) < n:
            got = s.recv(n - len(b))
            if not got:
                raise EOFError
            b += got
        return b

    def _answer(self, kind, b):
        if kind == VERSION:
            size, = struct.unpack_from("<I", b)
            return struct.pack("<I", min(size, 65536)) + struct.pack("<H", 8) + b"9P2000.L"
        if kind == FLUSH:
            return b""
        fid = struct.unpack_from("<I", b)[0]
        if kind == ATTACH:
            self.fids[fid] = self.top
            self.mounted.set()
            return qid(self.top)
        path = self.fids[fid]
        if kind == CLUNK:
            del self.fids[fid]
            return b""
        if kind == WALK:
            new, n = struct.unpack_from("<IH", b, 4)
            at, out = 10, []
            for _ in range(n):
                name, at = text(b, at)
                if name in ("", ".", "..") or "/" in name:
                    raise OSError(22, "name")
                path = f"{path}/{name}"
                if not os.path.lexists(path):
                    if not out:
                        raise OSError(2, "name")
                    return struct.pack("<H", len(out)) + b"".join(out)
                out.append(qid(path))
            self.fids[new] = path
            return struct.pack("<H", len(out)) + b"".join(out)
        if kind == GETATTR:
            s = os.lstat(path)
            return struct.pack("<Q", 0x7ff) + qid(path) + struct.pack("<3I15Q", s.st_mode | 0o777, 0, 0, s.st_nlink, 0, s.st_size, 4096, s.st_blocks,
                                                                      int(s.st_atime), 0, int(s.st_mtime), 0, int(s.st_ctime), 0, 0, 0, 0, 0)
        if kind == LOPEN:
            return qid(path) + struct.pack("<I", 0)
        if kind == STATFS:
            return struct.pack("<2I6QI", 0x01021997, 4096, 1000, 500, 500, 0, 0, 0, 255)
        if kind == READDIR:
            _, start, count = struct.unpack("<IQI", b)
            out = b""
            for i, name in enumerate([".", ".."] + sorted(os.listdir(path))):
                raw = os.fsencode(name)
                if i < start:
                    continue
                if len(out) + 24 + len(raw) > count:
                    break
                there = path if i < 2 else f"{path}/{name}"
                out += qid(there) + struct.pack("<QBH", i + 1, 4 if os.path.isdir(there) else 8, len(raw)) + raw
            return struct.pack("<I", len(out)) + out
        if kind == READ:
            _, start, count = struct.unpack("<IQI", b)
            with open(path, "rb") as f:
                f.seek(start)
                got = f.read(min(count, 60000))
            return struct.pack("<I", len(got)) + got
        if kind == UNLINKAT:
            name, at = text(b, 4)
            if name in ("", ".", "..") or "/" in name:
                raise OSError(22, "name")
            self.removed.append(name)
            (os.rmdir if struct.unpack_from("<I", b, at)[0] & 0x200 else os.unlink)(f"{path}/{name}")
            return b""
        raise OSError(95, "not supported")
