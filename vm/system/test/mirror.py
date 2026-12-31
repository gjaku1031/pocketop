"""우분투의 저장소 노릇을 하는 가까운 캐시. 시험이 같은 것을 되풀이해 받지 않게 하고, 저장소가 고장 난 때를 흉내 낸다.

이름 서버(53)와 HTTP(80)를 함께 연다. 게스트가 우분투의 주소를 물으면 이 기계를 답하고, 온 요청은 받아 둔 것이나 진짜 저장소의
것으로 답한다. 게스트의 것은 한 줄도 바꾸지 않으므로 해시와 서명은 게스트가 진짜로 확인한다.
"""
import http.client
import http.server
import os
import shutil
import socket
import socketserver
import struct
import sys
import threading
import time

# 목록은 날마다 바뀐다. 시험 하나가 도는 동안에는 바뀌지 않게 하루를 쥔다
FRESH = 24 * 3600


def lasting(path):
    """이름이 같으면 내용도 같은 것"""
    return "/pool/" in path or "/by-hash/" in path or path.endswith(".tar.gz")


class Mirror:
    """upstream: 이름 → 진짜 주소들. answer: 게스트가 이 기계를 부르는 주소.

    sent: 게스트에 보낸 바이트. asked: 온 주소들. faults: 주소의 끝 → 404 | "corrupt"(내용 한 곳을 바꾼다)
    """

    def __init__(self, cache, answer, upstream):
        self.cache, self.answer, self.upstream = cache, answer, upstream
        self.sent, self.asked, self.faults = 0, [], {}
        self.locks, self.guard = {}, threading.Lock()
        mirror = self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *a):
                pass

            def do_GET(self):
                mirror.serve(self)

        class Names(socketserver.BaseRequestHandler):
            def handle(self):
                mirror.name(*self.request, self.client_address)

        web = http.server.ThreadingHTTPServer(("0.0.0.0", 80), Handler)
        names = socketserver.ThreadingUDPServer(("0.0.0.0", 53), Names)
        for server in (web, names):
            server.daemon_threads = True
            threading.Thread(target=server.serve_forever, daemon=True).start()

    def name(self, q, sock, client):
        """A 하나만 안다. 나머지 이름은 없다고 답한다: 시험은 우분투의 저장소에만 닿는다"""
        at, labels = 12, []
        while q[at]:
            labels.append(q[at + 1:at + 1 + q[at]].decode().lower())
            at += q[at] + 1
        known = ".".join(labels) in self.upstream
        body = b""
        if known and struct.unpack(">H", q[at + 1:at + 3])[0] == 1:
            body = b"\xc0\x0c" + struct.pack(">HHIH", 1, 1, 60, 4) + socket.inet_aton(self.answer)
        sock.sendto(q[:2] + struct.pack(">HHHHH", 0x8180 if known else 0x8183, 1, bool(body), 0, 0) + q[12:at + 5] + body, client)

    def fetch(self, host, path, file):
        """주소가 여럿이고 그 가운데 하나가 답하지 않는 일이 잦다. 차례로 묻는다"""
        code = 504
        for address in self.upstream[host]:
            try:
                con = http.client.HTTPConnection(address, timeout=10)
                con.request("GET", path, headers={"Host": host, "User-Agent": "mirror"})
                r = con.getresponse()
                if r.status != 200:
                    code = r.status
                    continue
                os.makedirs(os.path.dirname(file), exist_ok=True)
                with open(file + ".part", "wb") as f:
                    shutil.copyfileobj(r, f)
                if not r.length:
                    os.replace(file + ".part", file)
                    return 200
            except OSError as e:
                print("mirror:", host, address, e, file=sys.stderr, flush=True)
        return code

    def serve(self, h):
        def refuse(code):
            h.send_response(code)
            h.send_header("Content-Length", "0")
            h.end_headers()

        host = h.headers.get("Host", "").split(":")[0]
        path = os.path.normpath(h.path.split("?")[0])
        self.asked.append(host + path)
        fault = next((what for end, what in self.faults.items() if path.endswith(end)), None)
        if host not in self.upstream or fault == 404:
            return refuse(404)
        file = os.path.join(self.cache, host, path.lstrip("/"))
        with self.guard:
            lock = self.locks.setdefault(file, threading.Lock())
        with lock:
            had = os.path.isfile(file) and (lasting(path) or time.time() - os.path.getmtime(file) < FRESH)
            code = 200 if had else self.fetch(host, h.path, file)
        if code != 200:
            return refuse(code)
        with open(file, "rb") as f:
            size = os.fstat(f.fileno()).st_size
            want = h.headers.get("Range", "")
            start = int(want[6:-1]) if want.startswith("bytes=") and want.endswith("-") else 0  # 이어 받기
            if start and start >= size:
                return refuse(416)
            h.send_response(206 if start else 200)
            if start:
                h.send_header("Content-Range", f"bytes {start}-{size - 1}/{size}")
            h.send_header("Content-Length", str(size - start))
            h.send_header("Accept-Ranges", "bytes")
            h.end_headers()
            f.seek(start)
            try:
                while piece := f.read(65536):
                    if fault == "corrupt" and f.tell() == size:
                        piece = piece[:-1] + bytes([piece[-1] ^ 1])
                    h.wfile.write(piece)
                    self.sent += len(piece)
            except OSError:
                h.close_connection = True  # 시험이 전원을 끊었다
