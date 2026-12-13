#!/usr/bin/env python3
"""보고 서버의 시험. 쓰는 법: python3 server/report/report_server_test.py

127.0.0.1 의 빈 포트에 진짜 서버를 띄우고 소켓으로 묻는다. 30일과 한 시간은 시계를 바꿔 끼워 당긴다. 몇 초.
"""
import contextlib
import gzip
import http.client
import io
import ipaddress
import json
import random
import re
import resource
import signal
import socket
import sqlite3
import subprocess
import sys
import tempfile
import threading
import time
import tracemalloc
import unittest
import zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import report_server as rs  # noqa: E402

DAY = 24 * 3600
# 깊이 겹친 보고를 펴는 명령이 쓸 수 있는 메모리. 코드가 틀려도 돌리는 기계의 메모리를 다 쓰지 않게 묶는다
COMMAND_MEMORY = 256 << 20
LOOPBACK = (ipaddress.ip_network("127.0.0.0/8"),)


def report(**more):
    return {"schema": 1, "kind": "java", "time": "2026-12-13T11:22:33Z", "app": {"version": "0.3.0"}, "device": {"model": "SM-X000"},
            "stack": "java.lang.IllegalStateException\n\tat a.B.c", "log": "", **more}


def nested(depth):
    return [] if depth == 1 else [nested(depth - 1)]


def deep(depth):
    """app.version 이 그만큼 겹친 보고. json.dumps 는 이만큼 겹친 것을 쓰지 못해 글로 잇는다"""
    return json.dumps(report()).encode().replace(b'"version": "0.3.0"', b'"version": ' + b"[" * depth + b"]" * depth)


def sized(size):
    """딱 그 크기의 보고"""
    empty = len(json.dumps(report()).encode())
    return json.dumps(report(log="a" * (size - empty))).encode()


class Clock:
    def __init__(self, now=1_800_000_000):
        self.now = now

    def __call__(self):
        return self.now


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.db = Path(self.folder.name) / "reports.db"
        self.clock, self.rate_clock = Clock(), Clock(1000)
        self.logged = io.StringIO()
        redirect = contextlib.redirect_stdout(self.logged)
        redirect.__enter__()
        self.addCleanup(redirect.__exit__, None, None, None)

    def start(self, max_total=512 << 20, **options):
        options = {"per_hour": 1000, "trusted": LOOPBACK, "rate_clock": self.rate_clock, **options}
        server = rs.Server(("127.0.0.1", 0), rs.Store(self.db, max_total, self.clock), **options)
        thread = threading.Thread(target=server.serve_forever, kwargs={"poll_interval": 0.02})
        thread.start()

        def stop():
            server.shutdown()
            thread.join()
            server.server_close()
        self.addCleanup(stop)
        self.server = server
        return server

    def ask(self, method, path, body=None, headers=None):
        """(상태, 답, 머리글)"""
        c = http.client.HTTPConnection(*self.server.server_address, timeout=20)
        with contextlib.closing(c):
            c.request(method, path, body, headers or {})
            r = c.getresponse()
            data = r.read()
        return r.status, json.loads(data) if data else None, r.headers

    def post(self, body, **headers):
        if isinstance(body, dict):
            body = json.dumps(body, ensure_ascii=False).encode()
        return self.ask("POST", "/v1/reports", body, {"Content-Type": "application/json", **{k.replace("_", "-"): v for k, v in headers.items()}})

    def raw(self, data):
        """소켓에 그대로 보내고 끝까지 받는다"""
        with socket.create_connection(self.server.server_address, timeout=20) as s:
            s.sendall(data)
            return b"".join(iter(lambda: s.recv(65536), b""))

    def count(self):
        with contextlib.closing(sqlite3.connect(self.db)) as db:
            return db.execute("SELECT COUNT(*) FROM reports").fetchone()[0]


class Receiving(ServerTest):
    def test_report_gets_an_unguessable_number_and_is_kept_as_sent(self):
        self.start()
        sent = json.dumps(report(log="한글 로그", extra={"나중 칸": [1, 2]}), ensure_ascii=False, indent=1).encode()
        status, answer, headers = self.post(sent)
        self.assertEqual(status, 201)
        self.assertRegex(answer["id"], r"\A[0-9a-z]{26}\Z")
        self.assertEqual(headers["Content-Type"], "application/json")
        self.assertEqual(self.server.store.get(answer["id"]), sent)
        self.assertNotEqual(self.post(sent)[1]["id"], answer["id"])

    def test_example_in_the_contract_is_accepted(self):
        self.start()
        contract = (HERE.parents[1] / "docs/report-api.md").read_text(encoding="utf-8")
        self.assertEqual(self.post(re.search(r"```json\n(.*?)```", contract, re.S)[1].encode())[0], 201)

    def test_gzip(self):
        self.start()
        sent = json.dumps(report()).encode()
        status, answer, _ = self.post(gzip.compress(sent), Content_Encoding="gzip")
        self.assertEqual(status, 201)
        self.assertEqual(self.server.store.get(answer["id"]), sent)

    def test_chunked_body_as_cloudflared_may_send_it(self):
        self.start()
        sent = json.dumps(report(log="a" * 5000)).encode()
        status, answer, _ = self.post(iter([sent[:10], sent[10:4000], sent[4000:]]))
        self.assertEqual(status, 201)
        self.assertEqual(self.server.store.get(answer["id"]), sent)

    def test_no_way_to_read_a_report(self):
        self.start()
        id_ = self.post(report())[1]["id"]
        for method, path, status in (("GET", f"/v1/reports/{id_}", 405), ("HEAD", f"/v1/reports/{id_}", 405), ("GET", "/v1/reports", 405),
                                     ("PUT", "/v1/reports", 405), ("GET", "/", 404), ("GET", "/v1/reports.db", 404)):
            with self.subTest(method=method, path=path):
                self.assertEqual(self.ask(method, path)[0], status)

    def test_broken_reports_are_refused_and_not_kept(self):
        self.start()
        good = json.dumps(report()).encode()
        without_log = {k: v for k, v in report().items() if k != "log"}
        bad = {
            "빈 본문": b"", "JSON 아님": b"hello", "잘린 JSON": good[:-5], "뒤에 더 있음": good + b"{}", "객체 아님": b"[]",
            "UTF-8 아님": json.dumps(report(log="가"), ensure_ascii=False).encode("cp949"), "UTF-16": json.dumps(report()).encode("utf-16"),
            "끝없이 겹친 배열": b"[" * 400_000, "NaN": good.replace(b'"schema": 1', b'"schema": 1, "x": NaN'),
            "너무 긴 수": good.replace(b'"schema": 1', b'"schema": 1, "x": ' + b"9" * 10_000),
            "다른 schema": report(schema=2), "schema 가 true": report(schema=True), "모르는 kind": report(kind="anr"), "kind 가 배열": report(kind=[]),
            "app 이 글": report(app="0.3.0"), "device 가 null": report(device=None), "stack 이 배열": report(stack=[]), "빈 time": report(time=" "),
            "log 없음": without_log, "21겹": report(extra=nested(20)), "app 안이 2만 겹": deep(20_000), "5만 겹": deep(50_000),
        }
        for name, body in bad.items():
            with self.subTest(name):
                status, answer, _ = self.post(body)
                self.assertEqual((status, list(answer)), (400, ["error"]))
        self.assertEqual(self.count(), 0)
        self.assertNotIn("실패", self.logged.getvalue())

    def test_twenty_levels_are_accepted(self):
        self.start()
        self.assertEqual(self.post(report(extra=nested(19)))[0], 201)

    def test_content_type_must_be_json(self):
        self.start()
        body = json.dumps(report()).encode()
        for type_ in ("text/plain", "application/x-www-form-urlencoded", ""):
            with self.subTest(type_):
                self.assertEqual(self.post(body, Content_Type=type_)[0], 415)
        self.assertEqual(self.post(body, Content_Type="application/json; charset=utf-8")[0], 201)
        self.assertEqual(self.post(body, Content_Encoding="br")[0], 415)


class Size(ServerTest):
    def test_exactly_512_kb_is_accepted_and_one_more_byte_is_413(self):
        self.start()
        self.assertEqual(self.post(sized(rs.MAX_BODY))[0], 201)
        self.assertEqual(self.post(sized(rs.MAX_BODY + 1))[0], 413)
        self.assertEqual(self.post(gzip.compress(sized(rs.MAX_BODY)), Content_Encoding="gzip")[0], 201)
        self.assertEqual(self.post(gzip.compress(sized(rs.MAX_BODY + 1)), Content_Encoding="gzip")[0], 413)
        self.assertEqual(self.count(), 2)

    def test_sender_of_a_much_larger_body_still_sees_413(self):
        self.start()
        self.assertEqual(self.post(b"a" * (3 << 20))[0], 413)
        self.assertEqual(self.post(iter([b"a" * 60_000] * 40))[0], 413)

    def test_gzip_bomb_is_not_unpacked(self):
        self.start()
        squeeze = zlib.compressobj(9, wbits=31)
        zeros = bytes(1 << 20)
        bomb = b"".join(squeeze.compress(zeros) for _ in range(400)) + squeeze.flush()   # 400MB → 400KB
        self.assertLess(len(bomb), rs.MAX_BODY)
        tracemalloc.start()
        self.addCleanup(tracemalloc.stop)
        self.assertEqual(self.post(bomb, Content_Encoding="gzip")[0], 413)
        self.assertLess(tracemalloc.get_traced_memory()[1], 8 << 20)

    def test_broken_gzip(self):
        self.start()
        good = gzip.compress(json.dumps(report()).encode())
        for name, body in {"gzip 아님": b"hello", "잘림": good[:-4], "빈 본문": b"", "묶음 둘": good + gzip.compress(b" "), "뒤에 쓰레기": good + b"x",
                           "검사합 틀림": good[:-8] + bytes(8)}.items():
            with self.subTest(name):
                self.assertEqual(self.post(body, Content_Encoding="gzip")[0], 400)
        self.assertEqual(self.count(), 0)

    def test_full_storage_is_503_and_unhealthy_until_something_is_deleted(self):
        self.start(max_total=rs.MAX_BODY + 400)
        self.assertEqual(self.ask("GET", "/healthz")[0], 200)
        noise = random.Random(1).randbytes(200_000).hex()   # 줄지 않는 글
        id_ = self.post(report(log=noise))[1]["id"]
        for _ in range(3):
            status, _, headers = self.post(report(log=noise))
            if status == 503:
                break
        self.assertEqual(status, 503)
        self.assertGreater(int(headers["Retry-After"]), 0)
        self.assertEqual(self.ask("GET", "/healthz")[0], 503)
        self.assertEqual(self.ask("DELETE", f"/v1/reports/{id_}")[0], 204)
        self.assertEqual(self.post(report(log=noise))[0], 201)


class Rate(ServerTest):
    def test_429_until_the_hour_passes(self):
        self.start(per_hour=3)
        self.assertEqual([self.post(report())[0] for _ in range(3)], [201] * 3)
        self.rate_clock.now += 1000
        status, _, headers = self.post(report())
        self.assertEqual((status, headers["Retry-After"]), (429, "2600"))
        self.rate_clock.now += 2600
        self.assertEqual(self.post(report())[0], 201)

    def test_refused_reports_count_and_deletes_are_counted_apart(self):
        self.start(per_hour=2)
        self.assertEqual([self.post(b"x")[0] for _ in range(3)], [400, 400, 429])
        self.assertEqual([self.ask("DELETE", "/v1/reports/" + "0" * 26)[0] for _ in range(3)], [404, 404, 429])
        self.assertEqual(self.ask("GET", "/healthz")[0], 200)

    def test_each_visitor_behind_the_tunnel_has_its_own_count(self):
        self.start(per_hour=1)
        ask = lambda **h: self.post(report(), **h)[0]
        self.assertEqual([ask(CF_Connecting_IP="192.0.2.1"), ask(CF_Connecting_IP="192.0.2.2"), ask(CF_Connecting_IP="192.0.2.1")], [201, 201, 429])
        # 손님이 지어낼 수 있는 머리글로는 새 몫을 얻지 못한다
        self.assertEqual(ask(CF_Connecting_IP="192.0.2.1", X_Forwarded_For="192.0.2.9"), 429)
        # 같은 /64 는 한 손님
        self.assertEqual([ask(CF_Connecting_IP="2001:db8:0:1::1"), ask(CF_Connecting_IP="2001:db8:0:1:ffff::2"), ask(CF_Connecting_IP="2001:db8:0:2::1")], [201, 429, 201])

    def test_one_line_cannot_use_up_everyones_share(self):
        self.start(per_hour=30)
        statuses = [self.post(report(), CF_Connecting_IP=f"2001:db8:0:{n % 10:x}::1")[0] for n in range(300)]
        self.assertEqual((statuses.count(201), statuses.count(429)), (60, 240))
        self.assertEqual(self.post(report(), CF_Connecting_IP="2001:db8:1::1")[0], 201)
        self.assertEqual(self.post(report(), CF_Connecting_IP="192.0.2.1")[0], 201)
        # 지우기는 모두의 몫이 없어 회선으로 세지 않는다
        self.assertEqual(self.ask("DELETE", "/v1/reports/" + "0" * 26, headers={"CF-Connecting-IP": "2001:db8:0:1::1"})[0], 404)
        self.rate_clock.now += 3600
        self.assertEqual(self.post(report(), CF_Connecting_IP="2001:db8:0:1::1")[0], 201)

    def test_header_is_ignored_unless_the_proxy_is_trusted(self):
        self.start(per_hour=1, trusted=())
        self.assertEqual([self.post(report(), CF_Connecting_IP=f"192.0.2.{n}")[0] for n in (1, 2)], [201, 429])

    def test_client_of(self):
        of = lambda peer, *values: rs.client_of(peer, list(values), LOOPBACK)
        self.assertEqual(of("127.0.0.1", "192.0.2.1"), ("192.0.2.1", None))
        self.assertEqual(of("::ffff:127.0.0.1", "::ffff:192.0.2.1"), ("192.0.2.1", None))
        self.assertEqual(of("127.0.0.1", "2001:db8:1:2:3::4"), ("2001:db8:1:2::/64", "2001:db8:1::/48"))
        for values in ((), ("거짓",), ("192.0.2.1", "192.0.2.2"), ("192.0.2.1, 192.0.2.2",)):
            self.assertEqual(of("127.0.0.1", *values), ("127.0.0.1", None))
        self.assertEqual(of("198.51.100.7", "192.0.2.1"), ("198.51.100.7", None))

    def test_addresses_are_forgotten(self):
        clock = Clock(0)
        limit = rs.RateLimit(5, max_clients=3, clock=clock)
        for n in range(10):
            limit.wait(f"192.0.2.{n}")
        self.assertEqual(len(limit), 3)
        clock.now = 3600
        limit.forget_old()
        self.assertEqual(len(limit), 0)

    def test_no_address_or_number_is_written_anywhere(self):
        self.start(per_hour=3)
        id_ = self.post(report(), CF_Connecting_IP="192.0.2.77")[1]["id"]
        self.ask("DELETE", f"/v1/reports/{id_}", headers={"CF-Connecting-IP": "192.0.2.77"})
        self.ask("GET", "/192.0.2.77")
        self.raw(b"192.0.2.77 broken\r\n\r\n")
        self.server._log_tally()
        kept = b"".join(p.read_bytes() for p in Path(self.folder.name).iterdir()) + self.logged.getvalue().encode()
        self.assertIn("POST /v1/reports 201 1건".encode(), kept)
        for secret in (b"192.0.2.77", b"127.0.0.1", id_.encode()):
            self.assertNotIn(secret, kept)


    def test_log_does_not_grow_with_requests(self):
        self.start(per_hour=3)
        for n in range(50):
            self.ask("GET", "/healthz")
            self.ask("GET", f"/{n}")
            self.ask("PUT", "/v1/reports")
            self.post(b"x")
            self.raw(b"broken %d\r\n\r\n" % n)
        self.assertEqual(self.logged.getvalue(), "")
        self.server._log_tally()
        self.server._log_tally()
        lines = self.logged.getvalue().splitlines()
        self.assertEqual(len(lines), 1)
        for said in ("GET /healthz 200 50건", "GET ? 404 50건", "PUT /v1/reports 405 50건", "POST /v1/reports 400 3건", "POST /v1/reports 429 47건", "깨진 요청 400 50건"):
            self.assertIn(said, lines[0])

    def test_failures_are_logged_once_with_their_place(self):
        self.start()
        self.server.healthy = lambda: 1 // 0
        for _ in range(5):
            with self.assertRaises((http.client.HTTPException, OSError)):
                self.ask("GET", "/healthz")
        self.server._log_tally()
        self.assertEqual(self.logged.getvalue().count("요청을 다루다 실패: ZeroDivisionError"), 1)
        self.assertIn("다루다 실패 ZeroDivisionError 5건", self.logged.getvalue())

    def test_everyone_together_has_a_limit(self):
        self.start(saves_per_hour=2)
        self.assertEqual([self.post(report(), CF_Connecting_IP=f"192.0.2.{n}")[0] for n in range(3)], [201, 201, 503])
        self.assertEqual(self.post(b"x")[0], 400)
        self.rate_clock.now += 3600
        self.assertEqual(self.post(report())[0], 201)


class Deleting(ServerTest):
    def test_delete_by_number(self):
        self.start()
        id_, other = (self.post(report(log=f"지울 글 {n}"))[1]["id"] for n in "ab")
        status, answer, _ = self.ask("DELETE", f"/v1/reports/{id_}")
        self.assertEqual((status, answer), (204, None))
        self.assertEqual(self.ask("DELETE", f"/v1/reports/{id_}")[0], 404)
        self.assertIsNone(self.server.store.get(id_))
        self.assertIsNotNone(self.server.store.get(other))

    def test_wrong_numbers_are_404(self):
        self.start()
        id_ = self.post(report())[1]["id"]
        for wrong in ("", id_[:-1], id_ + "0", id_.upper(), "%", "' OR 1=1 --".replace(" ", "%20"), id_ + "/"):
            with self.subTest(wrong):
                self.assertEqual(self.ask("DELETE", f"/v1/reports/{wrong}")[0], 404)
        self.assertEqual(self.count(), 1)

    def test_deleted_text_does_not_stay_in_the_file(self):
        self.start()
        noise = random.Random(2).randbytes(30_000).hex()
        id_ = self.post(report(log=noise))[1]["id"]
        with contextlib.closing(sqlite3.connect(self.db)) as db:
            packed = db.execute("SELECT body FROM reports").fetchone()[0]
        piece = packed[10_000:10_100]
        self.assertIn(piece, self.db.read_bytes())
        self.ask("DELETE", f"/v1/reports/{id_}")
        self.assertNotIn(piece, self.db.read_bytes())

    def test_reports_go_away_after_30_days(self):
        self.start(housekeeping=0.02)
        old = self.post(report())[1]["id"]
        self.clock.now += DAY
        new = self.post(report())[1]["id"]
        self.clock.now += 29 * DAY - 1   # old 는 30일에서 1초 모자란다
        time.sleep(0.2)
        self.assertEqual(self.count(), 2)
        self.clock.now += 1
        end = time.monotonic() + 10
        while self.count() == 2 and time.monotonic() < end:
            time.sleep(0.02)
        self.assertIsNone(self.server.store.get(old))
        self.assertIsNotNone(self.server.store.get(new))

    def test_old_reports_go_away_at_start(self):
        store = rs.Store(self.db, clock=self.clock)
        store.add(json.dumps(report()).encode())
        self.clock.now += 31 * DAY
        self.start()
        self.assertEqual(self.count(), 0)


class Connections(ServerTest):
    def test_many_at_once(self):
        self.start()
        with ThreadPoolExecutor(80) as pool:
            answers = list(pool.map(lambda n: (n, self.post(report(log=f"{n}번"))), range(240)))
        self.assertEqual({a[0] for _, a in answers}, {201})
        self.assertEqual(len({a[1]["id"] for _, a in answers}), 240)
        for n, (_, answer, _) in answers:
            self.assertEqual(json.loads(self.server.store.get(answer["id"]))["log"], f"{n}번")

    def test_limit_holds_when_requests_race(self):
        self.start(per_hour=10)
        with ThreadPoolExecutor(40) as pool:
            statuses = list(pool.map(lambda _: self.post(report())[0], range(60)))
        self.assertEqual((statuses.count(201), statuses.count(429)), (10, 50))
        self.assertEqual(self.count(), 10)

    def test_one_number_is_deleted_once(self):
        self.start()
        id_ = self.post(report())[1]["id"]
        with ThreadPoolExecutor(20) as pool:
            statuses = list(pool.map(lambda _: self.ask("DELETE", f"/v1/reports/{id_}")[0], range(20)))
        self.assertEqual((statuses.count(204), statuses.count(404)), (1, 19))

    def test_dripping_sender_is_cut(self):
        self.start(deadline=0.5)
        with socket.create_connection(self.server.server_address, timeout=10) as s:
            s.sendall(b"POST /v1/reports HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nContent-Length: 1000\r\n\r\n")
            started = time.monotonic()
            with contextlib.suppress(OSError):
                while time.monotonic() - started < 8:
                    s.sendall(b" ")
                    time.sleep(0.05)
            self.assertLess(time.monotonic() - started, 4)
        self.assertEqual(self.post(report())[0], 201)
        self.assertEqual(self.count(), 1)

    def test_odd_framing(self):
        self.start()
        head = b"POST /v1/reports HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\n"
        body = json.dumps(report()).encode()
        for name, status, more in (
                ("길이 없음", 411, b"\r\n"),
                ("길이와 조각을 함께", 400, b"Content-Length: 5\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n"),
                ("길이 둘", 400, b"Content-Length: 5\r\nContent-Length: 6\r\n\r\nhello"),
                ("음수 길이", 400, b"Content-Length: -1\r\n\r\n"),
                ("아주 긴 길이", 413, b"Content-Length: " + b"9" * 5000 + b"\r\n\r\n"),
                ("깨진 조각", 400, b"Transfer-Encoding: chunked\r\n\r\nzz\r\n"),
                ("큰 조각", 413, b"Transfer-Encoding: chunked\r\n\r\nffffffff\r\n"),
                ("한 번에 둘", 201, b"Content-Length: %d\r\n\r\n%sDELETE / HTTP/1.1\r\n\r\n" % (len(body), body))):
            with self.subTest(name):
                got = self.raw(head + more)
                self.assertTrue(got.startswith(b"HTTP/1.1 %d " % status), got[:200])
                self.assertEqual(got.count(b"HTTP/1.1 "), 1)
        self.assertTrue(self.raw(b"nonsense\r\n\r\n").find(b"bad request") >= 0)

    def test_expect_continue_is_answered_after_the_checks(self):
        self.start()
        body = json.dumps(report()).encode()
        head = "POST /v1/reports HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nExpect: 100-continue\r\nContent-Length: %d\r\n\r\n"
        with socket.create_connection(self.server.server_address, timeout=10) as s:
            s.sendall((head % len(body)).encode())
            self.assertIn(b" 100 ", s.recv(1000))
            s.sendall(body)
            self.assertIn(b" 201 ", s.recv(1000))
        with socket.create_connection(self.server.server_address, timeout=10) as s:
            s.sendall((head % 9_999_999).encode())
            self.assertIn(b" 413 ", s.recv(1000))

    def test_health_notices_that_cleaning_stopped(self):
        self.start()
        self.assertEqual(self.ask("GET", "/healthz")[0:2], (200, {"ok": True}))
        self.server._cleaned -= 3 * rs.HOUSEKEEPING_SECONDS + 61
        self.assertEqual(self.ask("GET", "/healthz")[0], 503)


class Commands(unittest.TestCase):
    """서버를 프로세스로 띄우고 같은 파일을 명령으로 본다"""

    def test_serve_list_show_delete_purge(self):
        with tempfile.TemporaryDirectory() as folder:
            db = Path(folder) / "reports.db"
            tool = [sys.executable, "-B", str(HERE / "report_server.py"), "--db", str(db)]
            run = lambda *args: subprocess.run([*tool, *args], capture_output=True, text=True, encoding="utf-8")
            self.assertNotEqual(run("list").returncode, 0)
            self.assertFalse(db.exists())
            with socket.socket() as s:
                s.bind(("127.0.0.1", 0))
                port = s.getsockname()[1]
            server = subprocess.Popen([*tool, "serve", "--listen", f"127.0.0.1:{port}"], stdout=subprocess.PIPE, text=True, encoding="utf-8")
            try:
                self.assertIn("보고를 받는다", server.stdout.readline())
                c = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
                # 터미널을 조종하는 글자 (C1 의 CSI, 글 방향 바꾸기)와 짝 없는 서러게이트
                evil = report(stack="Crash\x1b[2J\n\tat \x9b2J‮", log="\ud800 끝")
                c.request("POST", "/v1/reports", json.dumps(evil), {"Content-Type": "application/json"})
                id_ = json.loads(c.getresponse().read())["id"]
                self.assertEqual(db.stat().st_mode & 0o077, 0)
                listed, shown = run("list"), run("show", id_)
                self.assertIn(id_, listed.stdout)
                self.assertIn("SM-X000", listed.stdout)
                self.assertIn("\n\tat ", shown.stdout)
                self.assertIn("끝", shown.stdout)
                for out in (listed.stdout, shown.stdout):
                    self.assertFalse(set(out) & set("\x1b\x9b‮"))
                self.assertEqual(json.loads(run("show", id_, "--raw").stdout), evil)
                self.assertEqual(run("purge").stdout, "0건을 지웠다\n")
                self.assertEqual(run("delete", id_).stdout, "1건을 지웠다\n")
                self.assertNotEqual(run("delete", id_).returncode, 0)
                self.assertNotEqual(run("show", id_).returncode, 0)
            finally:
                server.send_signal(signal.SIGTERM)
                out, _ = server.communicate(timeout=40)
            self.assertEqual(server.returncode, 0)
            self.assertIn("끝냈다", out)

    def test_unreadable_reports_do_not_stop_the_commands(self):
        with tempfile.TemporaryDirectory() as folder:
            db = Path(folder) / "reports.db"
            store = rs.Store(db)
            # 받을 때의 검사를 거치지 않고 바로 넣는다
            bad = {name: store.add(body) for name, body in {"2만 겹": deep(20_000), "5만 겹": deep(50_000), "JSON 아님": b"x", "칸 없음": b"{}"}.items()}
            bad["깨진 압축"] = store.add(b"{}")
            with contextlib.closing(sqlite3.connect(db)) as raw, raw:
                raw.execute("UPDATE reports SET body = x'00' WHERE id = ?", (bad["깨진 압축"],))
            long = store.add(json.dumps(report(app={"version": "9" * 400_000, "channel": {"a": 1}})).encode())
            wide = store.add(sized(400_000).replace(b'"log": "' + b"a" * 300_000, b'"x": ' + b"[" * 18 + b"0," * 149_000 + b"0" + b"]" * 18 + b', "log": "'))

            def run(*args):
                return subprocess.run([sys.executable, "-B", str(HERE / "report_server.py"), "--db", str(db), *args], capture_output=True, text=True,
                                      encoding="utf-8", timeout=60, preexec_fn=lambda: resource.setrlimit(resource.RLIMIT_DATA, (COMMAND_MEMORY, COMMAND_MEMORY)))
            listed = run("list")
            self.assertEqual((listed.returncode, listed.stderr), (0, ""))
            lines = {line.split()[0]: line for line in listed.stdout.splitlines()}
            self.assertEqual(set(lines), {*bad.values(), long, wide})
            for name, id_ in bad.items():
                with self.subTest(name):
                    self.assertIn("읽지 못함", lines[id_])
            self.assertLess(len(lines[long]), 300)
            for name in ("2만 겹", "5만 겹"):
                shown = run("show", bad[name])
                self.assertNotEqual(shown.returncode, 0)
                self.assertIn("펴 보일 수 없는 보고", shown.stderr)
                self.assertNotIn("Traceback", shown.stderr)
                self.assertEqual(len(run("show", bad[name], "--raw").stdout), len(deep(20_000 if name == "2만 겹" else 50_000)))
            self.assertEqual(run("show", wide).returncode, 0)   # 받아 주는 것 가운데 펴면 가장 긴 꼴
            self.assertEqual(run("delete", *bad.values()).stdout, "5건을 지웠다\n")


if __name__ == "__main__":
    unittest.main()
