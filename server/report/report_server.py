#!/usr/bin/env python3
"""앱의 크래시 보고를 받는 서버 (#22). 규약은 docs/report-api.md, 띄우는 법은 README.md. 파이썬 3.10 이상의 표준 라이브러리만 쓴다.

  report_server.py --db 파일 serve          받기 (기본 127.0.0.1:8722)
  report_server.py --db 파일 list           들어온 보고를 새것부터
  report_server.py --db 파일 show <번호>    보고 하나. --raw 는 받은 JSON 그대로
  report_server.py --db 파일 delete <번호>  지우기 (여러 개도 된다)
  report_server.py --db 파일 purge          30일 지난 것 지우기 (serve 가 스스로 하는 일을 지금 한 번)

손님의 주소는 횟수를 셀 때만 메모리에 둔다. 저장하거나 로그에 적지 않는다. 보고 번호를 알면 지울 수 있으므로 번호도 로그에 적지 않는다.
"""
import argparse
import contextlib
import ipaddress
import json
import math
import os
import re
import secrets
import signal
import socket
import socketserver
import sqlite3
import sys
import threading
import time
import traceback
import unicodedata
import zlib
from collections import Counter, OrderedDict, deque
from http.server import BaseHTTPRequestHandler, HTTPServer

MAX_BODY = 512 * 1024           # 푼 것과 받은 것 모두
MAX_DEPTH = 20                  # 규약의 칸은 두 겹이다. 깊이 겹치면 펴서 보일 때 글이 깊이의 제곱으로 늘고, 아주 깊으면 읽지도 못한다
KEEP_SECONDS = 30 * 24 * 3600
HOUSEKEEPING_SECONDS = 600      # 30일 지난 보고와 한 시간 지난 주소를 이 간격으로 지운다
RATE_WINDOW = 3600
SAVES_PER_HOUR = 300            # 모든 손님을 합쳐. 주소를 바꿔 가며 보내도 저장소가 금방 차지 않게
MAX_CLIENTS = 50_000            # 횟수를 세는 주소의 상한: 주소를 바꿔 가며 보내도 메모리가 늘지 않게
MAX_CONNECTIONS = 32
READ_TIMEOUT = 10               # 한 번 읽기를 기다리는 초
REQUEST_DEADLINE = 30           # 요청 하나의 초. 읽기 제한만 두면 조금씩 흘려 보내는 손님이 자리를 끝없이 차지한다
RETRY_BUSY = 600

ID_ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz"   # 사람이 옮겨 적을 수 있게 i l o u 를 뺀 32자, 26자면 130비트
ID_PATH = re.compile(r"/v1/reports/([0-9a-z]{26})")


class Refused(Exception):
    """규약에 있는 거절. 까닭은 답의 error 로 나간다"""

    def __init__(self, status, why, **headers):
        super().__init__(why)
        self.status, self.why = status, why
        self.headers = {k.replace("_", "-"): str(v) for k, v in headers.items()}


class StoreFull(Exception):
    pass


class Store:
    """SQLite 파일 하나. 일마다 새로 연결하므로 명령과 서버가 같은 파일을 함께 써도 된다"""

    def __init__(self, path, max_total=512 << 20, clock=time.time):
        self.path, self.max_total, self.clock = str(path), max_total, clock
        self._writing = threading.Lock()   # 서버 안에서는 줄을 세운다: SQLite 의 잠금 기다리기는 차례를 지키지 않는다
        with self._open() as db:
            # received 와 size 를 함께 색인해 모두 더할 때 본문을 읽지 않는다
            db.executescript("""
                CREATE TABLE IF NOT EXISTS reports(id TEXT PRIMARY KEY, received INTEGER NOT NULL, size INTEGER NOT NULL, body BLOB NOT NULL);
                CREATE INDEX IF NOT EXISTS reports_received ON reports(received, size);
            """)

    @contextlib.contextmanager
    def _open(self):
        with contextlib.closing(sqlite3.connect(self.path, timeout=10, isolation_level=None)) as db:
            db.execute("PRAGMA secure_delete=ON")   # 지운 보고의 글이 파일의 빈자리에 남지 않게 0 으로 덮는다
            yield db

    @contextlib.contextmanager
    def _write(self):
        with self._writing, self._open() as db:
            db.execute("BEGIN IMMEDIATE")
            with db:
                yield db

    @staticmethod
    def _total(db):
        return db.execute("SELECT COALESCE(SUM(size), 0) FROM reports").fetchone()[0]

    def add(self, body):
        packed = zlib.compress(body)
        id_ = "".join(secrets.choice(ID_ALPHABET) for _ in range(26))
        with self._write() as db:
            if self._total(db) + len(packed) > self.max_total:
                raise StoreFull
            db.execute("INSERT INTO reports VALUES(?, ?, ?, ?)", (id_, int(self.clock()), len(packed), packed))
        return id_

    def delete(self, id_):
        with self._write() as db:
            return db.execute("DELETE FROM reports WHERE id = ?", (id_,)).rowcount > 0

    def purge(self):
        with self._write() as db:
            return db.execute("DELETE FROM reports WHERE received <= ?", (int(self.clock()) - KEEP_SECONDS,)).rowcount

    def get(self, id_):
        with self._open() as db:
            row = db.execute("SELECT body FROM reports WHERE id = ?", (id_,)).fetchone()
        return zlib.decompress(row[0]) if row else None

    def newest(self, limit):
        """(번호, 받은 때). 본문은 하나씩 get 으로 읽는다: 한꺼번에 풀면 수백 MB 가 될 수 있다"""
        with self._open() as db:
            return db.execute("SELECT id, received FROM reports ORDER BY received DESC, rowid DESC LIMIT ?", (limit,)).fetchall()

    def has_room(self):
        with self._open() as db:
            return self._total(db) + MAX_BODY <= self.max_total


class RateLimit:
    """주소마다 지난 한 시간의 요청 수. 메모리에만 있다"""

    def __init__(self, per_window, window=RATE_WINDOW, max_clients=MAX_CLIENTS, clock=time.monotonic):
        self.per_window, self.window, self.max_clients, self.clock = per_window, window, max_clients, clock
        self._hits = OrderedDict()   # 주소 → 때들. 마지막으로 받아 준 때가 오래된 주소가 앞
        self._lock = threading.Lock()

    def wait(self, client):
        """받아도 되면 세고 0, 아니면 기다릴 초"""
        with self._lock:
            now = self.clock()
            self._forget(now)
            hits = self._hits.get(client)
            if hits is None:
                hits = self._hits[client] = deque()
            while hits and hits[0] <= now - self.window:
                hits.popleft()
            if len(hits) >= self.per_window:
                return max(1, math.ceil(hits[0] + self.window - now))
            hits.append(now)
            self._hits.move_to_end(client)
            if len(self._hits) > self.max_clients:
                self._hits.popitem(last=False)
            return 0

    def forget_old(self):
        with self._lock:
            self._forget(self.clock())

    def _forget(self, now):
        while self._hits:
            client, hits = next(iter(self._hits.items()))
            if hits[-1] > now - self.window:
                return
            del self._hits[client]

    def __len__(self):
        return len(self._hits)


def client_of(peer, cf_connecting_ip, trusted):
    """횟수를 셀 (손님, 회선). IPv6 는 한 집이 /64 를 통째로 쓰므로 그만큼을 한 손님으로 묶는다.
    회선 하나가 /64 를 여럿(/60, /56, 많으면 /48) 받기도 하므로 /48 을 회선으로 본다. IPv4 는 회선에 주소가 하나라 None.

    CF-Connecting-IP 는 Cloudflare 가 적지만 머리글은 누구나 보낼 수 있으므로, 바로 붙은 상대가 우리 cloudflared 일 때만 믿는다.
    X-Forwarded-For 는 보지 않는다: Cloudflare 가 손님이 보낸 값 뒤에 덧붙이므로 앞의 값을 지어낼 수 있다.
    """
    address = _ip(peer)
    if len(cf_connecting_ip) == 1 and any(address in net for net in trusted):
        with contextlib.suppress(ValueError):
            address = _ip(cf_connecting_ip[0].strip())
    if address.version == 6:
        return tuple(str(ipaddress.ip_network((int(address), bits), strict=False)) for bits in (64, 48))
    return str(address), None


def _ip(text):
    address = ipaddress.ip_address(text)
    return getattr(address, "ipv4_mapped", None) or address


def gunzip(data):
    """상한까지만 푼다: 작은 묶음이 몇 GB 로 풀려도 메모리는 상한만큼만 쓴다"""
    stream = zlib.decompressobj(wbits=16 + zlib.MAX_WBITS)
    try:
        out = stream.decompress(data, MAX_BODY + 1)
    except zlib.error:
        raise Refused(400, "broken gzip") from None
    if len(out) > MAX_BODY:
        raise Refused(413, "report is larger than 512 KB")
    if not stream.eof or stream.unused_data:
        raise Refused(400, "gzip must be one complete member")
    return out


def too_deep(value):
    """재귀 없이 한 겹씩 내려간다. 상한까지만 보므로 얼마나 깊든 하는 일이 같다"""
    level = [value]
    for _ in range(MAX_DEPTH):
        level = [child for v in level for child in (v.values() if isinstance(v, dict) else v) if isinstance(child, (dict, list))]
        if not level:
            return False
    return True


_parsing = threading.Lock()   # 512KB 의 JSON 도 풀면 수십 MB 가 될 수 있어 한 번에 하나만 읽는다


def check_report(body):
    def no_constant(name):
        raise ValueError(name)   # NaN 과 Infinity 는 JSON 이 아닌데 파이썬은 받아 준다

    with _parsing:
        try:
            report = json.loads(body.decode("utf-8"), parse_constant=no_constant)
        except (ValueError, RecursionError):
            raise Refused(400, "body is not UTF-8 JSON") from None
        if not isinstance(report, dict):
            raise Refused(400, "body must be a JSON object")
        if too_deep(report):
            raise Refused(400, f"JSON is nested deeper than {MAX_DEPTH} levels")
        # true == 1 이라 꼴까지 본다
        if type(report.get("schema")) is not int or report["schema"] != 1:
            raise Refused(400, "schema must be 1")
        if report.get("kind") not in ("java", "native"):
            raise Refused(400, "kind must be java or native")
        for name, type_, said in (("app", dict, "an object"), ("device", dict, "an object"), ("stack", str, "a string"), ("log", str, "a string"), ("time", str, "a string")):
            if not isinstance(report.get(name), type_):
                raise Refused(400, f"{name} must be {said}")
        if not report["time"].strip():
            raise Refused(400, "time must not be empty")


def log(line):
    print(line, flush=True)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    timeout = READ_TIMEOUT
    unread = False      # 본문을 다 읽지 않고 답한다
    expects = False     # 손님이 100 Continue 를 기다린다

    def setup(self):
        super().setup()
        self.deadline = threading.Timer(self.server.deadline, self._cut)
        self.deadline.daemon = True
        self.deadline.start()

    def _cut(self):
        with contextlib.suppress(OSError):
            self.connection.shutdown(socket.SHUT_RDWR)

    def finish(self):
        try:
            super().finish()
            if self.unread:
                self._discard()
        finally:
            self.deadline.cancel()

    def _discard(self):
        """읽지 않은 본문이 남은 채 닫으면 커널이 RST 를 보내 손님이 413 을 받지 못한다. 조금만 더 받아 버린다"""
        with contextlib.suppress(OSError):
            self.connection.shutdown(socket.SHUT_WR)
            self.connection.settimeout(2)
            left = 4 << 20
            while left > 0 and (got := self.connection.recv(65536)):
                left -= len(got)

    def handle_expect_100(self):
        self.expects = True   # 크기와 횟수를 본 뒤 본문을 읽을 때 답한다
        return True

    def _serve(self):
        path = self.path.split("?", 1)[0]
        route = "?"   # 로그에 적을 길. 손님이 보낸 글을 그대로 적지 않는다
        self.unread = "Content-Length" in self.headers or "Transfer-Encoding" in self.headers
        headers, answer = {}, None
        try:
            if path == "/healthz":
                route = path
                self._only("GET", "HEAD")
                if not self.server.healthy():
                    raise Refused(503, "not ready", Retry_After=RETRY_BUSY)
                status, answer = 200, {"ok": True}
            elif path == "/v1/reports":
                route = path
                self._only("POST")
                self._count(self.server.posts, self.server.lines)
                status, answer = 201, {"id": self._receive()}
            elif path.startswith("/v1/reports/"):
                route = "/v1/reports/*"
                self._only("DELETE")
                self._count(self.server.deletes)
                match = ID_PATH.fullmatch(path)
                if not match or not self.server.store.delete(match[1]):
                    raise Refused(404, "no such report")
                status = 204
            else:
                raise Refused(404, "no such path")
        except Refused as e:
            status, answer, headers = e.status, {"error": e.why}, e.headers
        except StoreFull:
            self.server.tally("저장소가 차서 받지 않음")
            status, answer, headers = 503, {"error": "storage is full"}, {"Retry-After": str(RETRY_BUSY)}
        except sqlite3.Error as e:
            self.server.tally(f"저장소 오류 {type(e).__name__} {e}")
            status, answer, headers = 503, {"error": "storage is not available"}, {"Retry-After": str(RETRY_BUSY)}
        self._answer(status, answer, headers)
        self.server.tally(f"{self.command} {route} {status}")

    do_GET = do_HEAD = do_POST = do_DELETE = do_PUT = do_PATCH = do_OPTIONS = _serve

    def _only(self, *methods):
        if self.command not in methods:
            raise Refused(405, "method not allowed", Allow=", ".join(methods))

    def _count(self, limit, line_limit=None):
        client, line = client_of(self.client_address[0], self.headers.get_all("CF-Connecting-IP", []), self.server.trusted)
        wait = limit.wait(client)
        if not wait and line is not None and line_limit is not None:
            wait = line_limit.wait(line)
        if wait:
            raise Refused(429, "too many requests", Retry_After=wait)

    def _receive(self):
        # 브라우저는 허락 없이 다른 사이트로 application/json 을 보내지 못한다: 남의 웹 페이지가 방문자를 시켜 보고를 넣지 못하게
        if self.headers.get_content_type() != "application/json":
            raise Refused(415, "Content-Type must be application/json")
        encoding = self.headers.get("Content-Encoding", "identity").strip().lower()
        if encoding not in ("identity", "gzip"):
            raise Refused(415, "Content-Encoding must be gzip or absent")
        body = self._body()
        if encoding == "gzip":
            body = gunzip(body)
        check_report(body)
        if wait := self.server.saves.wait("모두"):
            raise Refused(503, "too many reports from everyone", Retry_After=wait)
        return self.server.store.add(body)

    def _body(self):
        lengths, transfer = self.headers.get_all("Content-Length", []), self.headers.get_all("Transfer-Encoding", [])
        if transfer:
            # 앱이 길이를 적어 보내도 cloudflared 가 조각으로 바꿔 넘길 수 있다 (disableChunkedEncoding 을 켜지 않으면)
            if lengths or [t.strip().lower() for t in transfer] != ["chunked"]:
                raise Refused(400, "bad Transfer-Encoding")
            self._continue()
            body = self._chunks()
        else:
            if not lengths:
                raise Refused(411, "Content-Length is required")
            if len(lengths) != 1 or not re.fullmatch(r"[0-9]+", lengths[0].strip()):
                raise Refused(400, "bad Content-Length")
            digits = lengths[0].strip().lstrip("0") or "0"
            if len(digits) > 9 or int(digits) > MAX_BODY:
                raise Refused(413, "report is larger than 512 KB")
            self._continue()
            body = self._exactly(int(digits))
        self.unread = False
        return body

    def _continue(self):
        if self.expects:
            self.send_response_only(100)
            self.end_headers()

    def _exactly(self, size):
        data = self.rfile.read(size)
        if len(data) != size:
            raise Refused(400, "body ended early")
        return data

    def _chunks(self):
        out = bytearray()
        while True:
            match = re.fullmatch(rb"([0-9a-fA-F]{1,8})[ \t]*(?:;[^\r\n]*)?\r?\n", self.rfile.readline(1024))
            if not match:
                raise Refused(400, "bad chunk")
            size = int(match[1], 16)
            if len(out) + size > MAX_BODY:
                raise Refused(413, "report is larger than 512 KB")
            if size == 0:
                break
            out += self._exactly(size)
            if self.rfile.readline(3) not in (b"\r\n", b"\n"):
                raise Refused(400, "bad chunk")
        for _ in range(32):   # 꼬리 머리글은 쓰지 않는다. 빈 줄까지 읽어 버린다
            if self.rfile.readline(8192) in (b"\r\n", b"\n", b""):
                return bytes(out)
        raise Refused(400, "too many trailers")

    def _answer(self, status, answer, headers):
        body = b"" if answer is None else json.dumps(answer).encode() + b"\n"
        self.send_response_only(status)
        self.send_header("Date", self.date_time_string())
        for name, value in headers.items():
            self.send_header(name, value)
        if answer is not None:
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")   # 남은 본문을 다음 요청으로 읽는 일이 없게 요청마다 끊는다
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def send_error(self, code, message=None, explain=None):
        """요청 줄이나 머리글이 깨졌을 때 http.server 가 부른다"""
        self.unread = True
        self._answer(code, {"error": "bad request"}, {})
        self.server.tally(f"깨진 요청 {code}")

    def log_message(self, format, *args):
        pass   # 기본 로그는 손님의 주소와 요청 줄(번호)을 적는다


class Server(socketserver.ThreadingMixIn, HTTPServer):
    daemon_threads = False      # 끌 때 받던 보고를 마저 받는다 (길어야 deadline)
    request_queue_size = 128

    def __init__(self, address, store, *, trusted=(), per_hour=30, deadline=REQUEST_DEADLINE, housekeeping=HOUSEKEEPING_SECONDS,
                 saves_per_hour=SAVES_PER_HOUR, rate_clock=time.monotonic):
        self.store, self.trusted, self.deadline, self.housekeeping = store, trusted, deadline, housekeeping
        self.posts, self.deletes = RateLimit(per_hour, clock=rate_clock), RateLimit(per_hour, clock=rate_clock)
        # 한 회선이 /64 를 바꿔 가며 모두의 몫(saves)을 다 써서 남을 막지 못하게
        self.lines = RateLimit(per_hour * 2, clock=rate_clock)
        self.saves = RateLimit(saves_per_hour, clock=rate_clock)
        self._tally, self._tallying = Counter(), threading.Lock()
        self._slots = threading.BoundedSemaphore(MAX_CONNECTIONS)
        self._stopping = threading.Event()
        self._cleaned = time.monotonic()
        if ":" in address[0]:
            self.address_family = socket.AF_INET6
        super().__init__(address, Handler)
        self._clean()   # 꺼져 있던 사이에 30일이 지난 것부터
        self._keeper = threading.Thread(target=self._keep_house, name="housekeeping", daemon=True)
        self._keeper.start()

    def server_bind(self):
        socketserver.TCPServer.server_bind(self)   # HTTPServer 는 여기서 제 이름을 DNS 에 묻는다. 쓰지 않는 값이다
        self.server_name, self.server_port = self.server_address[:2]

    def process_request(self, request, client_address):
        self._slots.acquire()   # 자리가 날 때까지 다음 손님은 커널의 줄에서 기다린다. 자리는 deadline 안에 난다
        try:
            super().process_request(request, client_address)
        except BaseException:
            self._slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self._slots.release()

    def tally(self, what):
        """요청마다 한 줄씩 적으면 바깥 사람이 이 기계의 로그를 채울 수 있다. 세어 두었다가 청소할 때 한 줄로 적는다.
        what 은 우리가 정한 글이어야 한다: 손님이 보낸 글을 넣으면 종류가 끝없이 는다. 이번에 처음이면 참"""
        with self._tallying:
            self._tally[what] += 1
            return self._tally[what] == 1

    def _log_tally(self):
        with self._tallying:
            counted, self._tally = self._tally, Counter()
        if counted:
            log("요청: " + ", ".join(f"{what} {n}건" for what, n in sorted(counted.items())))

    def handle_error(self, request, client_address):
        error = sys.exc_info()[1]
        if isinstance(error, (ConnectionError, TimeoutError)):
            return   # 손님이 끊었다
        # 기본 구현은 손님의 주소를 적는다. 예외의 글에도 받은 값이 실릴 수 있어 종류와 자리만 적는다
        if self.tally(f"다루다 실패 {type(error).__name__}"):
            log(f"요청을 다루다 실패: {type(error).__name__}\n" + "".join(traceback.format_tb(error.__traceback__)))

    def _keep_house(self):
        while not self._stopping.wait(self.housekeeping):
            self._clean()

    def _clean(self):
        try:
            if gone := self.store.purge():
                log(f"30일 지난 보고 {gone}건을 지웠다")
            self._cleaned = time.monotonic()
        except sqlite3.Error as e:
            log(f"30일 지난 보고를 지우지 못했다: {type(e).__name__} {e}")
        for limit in (self.posts, self.deletes, self.lines):
            limit.forget_old()
        self._log_tally()

    def healthy(self):
        """받을 자리가 있고, 30일 지우기가 멈추지 않았는지"""
        return self.store.has_room() and time.monotonic() - self._cleaned < self.housekeeping * 3 + 60

    def server_close(self):
        self._stopping.set()
        super().server_close()
        self._keeper.join()
        self._log_tally()


def printable(text, keep="\n\t"):
    """남이 보낸 글이 터미널을 조종하지 못하게 제어 글자와 방향 글자를 \\x 꼴로 바꾼다"""
    def shown(match):
        c = match[0]
        return c if c in keep or unicodedata.category(c)[0] != "C" else c.encode("unicode_escape").decode()
    return re.sub(r"[^ -~]", shown, text)


def opened(body):
    """저장된 보고를 편다. 받을 때 걸렀어도 다시 본다: 상한이 생기기 전이나 손으로 넣은 것에 명령이 죽지 않게"""
    report = json.loads(body)
    if too_deep(report):
        raise ValueError("깊이 겹친 JSON")
    return report


def summary(body):
    report = opened(body)
    app, device = report["app"], report["device"]
    first = report["stack"].strip().split("\n", 1)[0]
    said = [report["kind"], app.get("version"), app.get("channel"), device.get("model"), device.get("android")]
    return "  ".join(printable(s[:40] if isinstance(s, str) else "?", keep="") for s in said) + "  " + printable(first[:100], keep="")


def full_text(body):
    report = opened(body)
    texts = {name: report.pop(name) for name in ("stack", "log")}
    parts = [json.dumps(report, ensure_ascii=False, indent=2)] + [f"== {name} ==\n{text}" for name, text in texts.items()]
    return printable("\n\n".join(parts))


def serve(args):
    host, _, port = args.listen.rpartition(":")
    server = Server((host.strip("[]"), int(port)), Store(args.db, args.max_total_mb << 20), trusted=args.trust_proxy, per_hour=args.per_hour)
    for sig in (signal.SIGTERM, signal.SIGINT):
        signal.signal(sig, lambda *_: threading.Thread(target=server.shutdown).start())   # shutdown 은 serve_forever 와 다른 스레드에서 불러야 한다
    log(f"보고를 받는다: {args.listen}, 믿는 프록시 {', '.join(map(str, args.trust_proxy)) or '없음'}")
    server.serve_forever()
    server.server_close()
    log("끝냈다")


def main():
    parser = argparse.ArgumentParser(description="앱의 크래시 보고를 받는 서버")
    parser.add_argument("--db", required=True, help="보고를 담는 SQLite 파일")
    commands = parser.add_subparsers(dest="command", required=True)
    run = commands.add_parser("serve", help="보고를 받는다")
    run.add_argument("--listen", default="127.0.0.1:8722")
    run.add_argument("--trust-proxy", action="append", default=[], type=ipaddress.ip_network, metavar="CIDR",
                     help="이 주소에서 온 요청만 CF-Connecting-IP 를 믿는다 (cloudflared 가 붙는 주소, 여러 번 쓸 수 있다)")
    run.add_argument("--per-hour", type=int, default=30, help="한 주소가 한 시간에 보내는 수 (지우기도 따로 이만큼, IPv6 의 /48 은 보내기 두 배)")
    run.add_argument("--max-total-mb", type=int, default=512, help="모두 합친 크기의 상한. 넘으면 503")
    commands.add_parser("list", help="들어온 보고를 새것부터").add_argument("--limit", type=int, default=50)
    show = commands.add_parser("show", help="보고 하나")
    show.add_argument("id")
    show.add_argument("--raw", action="store_true", help="받은 JSON 그대로 (파일로 받을 때)")
    commands.add_parser("delete", help="보고를 지운다").add_argument("ids", nargs="+", metavar="id")
    commands.add_parser("purge", help="30일 지난 보고를 지운다")
    args = parser.parse_args()

    os.umask(0o077)
    if args.command == "serve":
        return serve(args)
    if not os.path.exists(args.db):
        sys.exit(f"없는 파일: {args.db}")
    store = Store(args.db)
    if args.command == "list":
        for id_, received in store.newest(args.limit):
            try:
                body = store.get(id_)
                if body is None:
                    continue   # 그 사이에 지워졌다
                said = summary(body)
            except Exception as e:   # 무엇이 틀린 보고든 번호는 보여야 지울 수 있고, 다음 보고도 보인다
                said = f"(읽지 못함: {type(e).__name__})"
            print(id_, time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(received)), said, sep="  ")
    elif args.command == "purge":
        print(f"{store.purge()}건을 지웠다")
    elif args.command == "delete":
        gone = sum(map(store.delete, args.ids))
        print(f"{gone}건을 지웠다")
        if gone < len(args.ids):
            sys.exit(f"없는 번호 {len(args.ids) - gone}개")
    else:
        body = store.get(args.id)
        if body is None:
            sys.exit("없는 번호")
        if args.raw:
            sys.stdout.buffer.write(body)
        else:
            try:
                text = full_text(body)
            except (ValueError, RecursionError) as e:
                sys.exit(f"펴 보일 수 없는 보고: {type(e).__name__}. 받은 그대로는 --raw 로 파일에 받는다")
            print(text)


if __name__ == "__main__":
    main()
