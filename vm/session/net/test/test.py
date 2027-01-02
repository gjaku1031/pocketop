#!/usr/bin/env python3
"""포트 넘기기의 시험 (run.sh 가 컨테이너 안에서 부른다).

  guest   우분투. eth0 이 가상 머신의 네트워크(폰의 테더링), vsock0 은 vsock 을 대신하는 선이라 방화벽이 보지 않는다
  phone   앱. wlan0 은 와이파이, rmnet_data0 은 모바일 데이터, tun0 은 VPN
  laptop  와이파이와 VPN 의 다른 컴퓨터
  mobile  모바일 데이터 너머의 누군가
"""
import glob
import hashlib
import os
import re
import subprocess
import sys
import time

REPO = "/pocketop"
SRC = f"{REPO}/android/app/src"
PKG = "io/github/gjaku1031/pocketop"
HERE = f"{REPO}/vm/session/net"
BASE = 21000
WIFI, WIFI2, VPN, MOBILE = "192.0.2.1", "192.0.2.9", "198.51.100.1", "203.0.113.1"
FAR = "198.51.100.2"   # VPN 안의 컴퓨터. 이름은 그 VPN 의 이름 서버만 안다
SSH = ["-F", "none", "-i", "/tmp/key", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=no", "-o", "UserKnownHostsFile=/dev/null", "-o", "LogLevel=ERROR",
       "-o", "ConnectTimeout=5"]


def run(*cmd, ns=None, check=True, **kw):
    if ns:
        cmd = ("ip", "netns", "exec", ns, *cmd)
    p = subprocess.run(cmd, capture_output=True, text=True, timeout=kw.pop("timeout", 60), **kw)
    if check and p.returncode:
        raise AssertionError(f"{' '.join(cmd)}: {p.returncode}\n{p.stdout}{p.stderr}")
    return p


def start(*cmd, ns, log, **kw):
    return subprocess.Popen(("ip", "netns", "exec", ns, *cmd), stdout=kw.pop("stdout", open(log, "ab")), stderr=open(log, "ab"), **kw)


def until(what, done, s=15):
    end = time.monotonic() + s
    while not (got := done()):
        assert time.monotonic() < end, f"{what}: {s}초 안에 되지 않음"
        time.sleep(0.1)
    return got


def link(a, name_a, addr_a, b, name_b, addr_b):
    run("ip", "link", "add", name_a, "netns", a, "type", "veth", "peer", "name", name_b, "netns", b)
    for ns, name, addr in ((a, name_a, addr_a), (b, name_b, addr_b)):
        if addr:
            run("ip", "addr", "add", addr, "dev", name, ns=ns)
        run("ip", "link", "set", name, "up", ns=ns)


class App:
    def __init__(self):
        self.p = start("java", "-Xmx128m", "-cp", "/tmp/classes:/usr/share/java/json-android.jar", "io.github.gjaku1031.pocketop.net.Bench", "203.0.113.34", str(BASE), FAR,
                       ns="phone", log="/tmp/app.log", stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)

    def say(self, line):
        self.p.stdin.write(line + "\n")
        got = self.p.stdout.readline().strip()
        assert got, "앱이 죽음"
        return got

    def has(self, port):
        return re.search(rf"\b{port}\b", self.say("status").split("]")[0])


def sshd(port, *options, ns="guest", config="/dev/null"):
    args = [x for o in options for x in ("-o", o)]
    p = start("/usr/sbin/sshd", "-D", "-e", "-f", config, "-p", str(port), "-h", "/tmp/host", "-o", "PidFile=none", "-o", "AuthorizedKeysFile=/tmp/authorized",
              "-o", "StrictModes=no", "-o", "UsePAM=yes", "-o", "Subsystem=sftp internal-sftp", *args, ns=ns, log="/tmp/sshd.log")
    until(f"sshd {port}", lambda: listens(port, ns))
    return p


def listens(port, ns="guest"):
    return run("ss", "-Hltn", f"sport = :{port}", ns=ns).stdout.strip()


def web(app, port, *options, ns="guest"):
    """작은 웹 서버. 우분투의 것이면 앱이 들을 때까지"""
    p = start("python3", "-m", "http.server", str(port), "--directory", "/tmp/web", *options, ns=ns, log="/tmp/web.log")
    until(f"서버 {port}", lambda: listens(port, ns))
    if ns == "guest":
        until(f"포트 {port}", lambda: app.has(port))
    return p


def relay():
    p = start(os.environ["RELAY"], "-tcp", "203.0.113.34", "-tcp-base", str(BASE), ns="guest", log="/tmp/relay.log")
    until("relay", lambda: listens(BASE))
    return p


def stop(p):
    p.terminate()
    p.wait(10)


def ssh(*cmd, host=WIFI, port=8022, ns="laptop", user="ubuntu", options=(), check=True, **kw):
    return run("ssh", *SSH, *options, "-p", str(port), f"{user}@{host}", *cmd, ns=ns, check=check, **kw)


def knock(ns, host, port):
    """붙어 본다. 거절되면 None, 붙으면 첫 바이트들 (없이 닫히면 빈 것)"""
    code = f"""
import socket
try:
    s = socket.create_connection(({host!r}, {port}), 3)
except OSError:
    raise SystemExit(9)
s.settimeout(5)
try:
    print(s.recv(20))
except ConnectionError:
    print(b'')
"""
    p = run("python3", "-c", code, ns=ns, check=False)
    return None if p.returncode == 9 else p.stdout.strip()


def test_localhost(app):
    """우분투에서 띄운 서버가 폰의 localhost 에서 같은 번호로 보이고, 끝나면 닫힌다"""
    big = os.urandom(5 << 20)
    with open("/tmp/web/big", "wb") as f:
        f.write(big)
    any_address, six = web(app, 3000), web(app, 3001, "--bind", "::1")
    for port in (3000, 3001):
        run("curl", "-sSf", "-o", "/tmp/got", f"http://localhost:{port}/big", ns="phone")
        with open("/tmp/got", "rb") as f:
            assert hashlib.sha256(f.read()).digest() == hashlib.sha256(big).digest()
    assert knock("laptop", WIFI, 3000) is None, "와이파이의 다른 기계에는 보이지 않는다"
    stop(any_address)
    stop(six)
    until("닫힘", lambda: knock("phone", "127.0.0.1", 3000) is None)


def test_ssh(app):
    """허용한 SSH 에 와이파이와 VPN 에서 들어오고, 모바일 데이터에서는 닿지 않는다. 다른 서버는 ssh -L 로 본다"""
    # 벌은 기본값(한 번에 1~5초, 15초가 모이면 막음)보다 무겁게: 막히는 데까지 기다리지 않게
    daemon = sshd(22, "PasswordAuthentication=no", "KbdInteractiveAuthentication=no", "PerSourcePenalties=noauth:20s")
    page = web(app, 3000)
    assert knock("laptop", WIFI, 8022) is None, "허용하기 전"
    assert app.say("open 3000 3000") == "port_not_ssh"
    assert app.say("open 22 8022") == "ok"
    for host in (WIFI, VPN):
        who = ssh("echo $SSH_CONNECTION", host=host).stdout.split()[0]
        assert re.fullmatch(r"127\.[1-9]\d*\.\d+\.\d+", who), who
    assert knock("mobile", MOBILE, 8022) == "b''", "모바일로는 인사도 받지 못한다"
    data = os.urandom(8 << 20)
    p = subprocess.run(["ip", "netns", "exec", "laptop", "ssh", *SSH, "-p", "8022", f"ubuntu@{WIFI}", "cat"], input=data, capture_output=True, timeout=60)
    assert p.stdout == data, "8MB 가 갔다 온다"
    tunnel = start("ssh", *SSH, "-N", "-L", "3000:localhost:3000", "-p", "8022", f"ubuntu@{WIFI}", ns="laptop", log="/tmp/tunnel.log")
    until("ssh -L", lambda: run("curl", "-sf", "-o", "/dev/null", "http://localhost:3000/", ns="laptop", check=False).returncode == 0)
    stop(tunnel)
    stop(page)
    # 비밀번호를 거듭 틀리는 기계가 다른 기계까지 막지 않는다
    for _ in range(2):
        ssh("true", ns="mobile2", host=WIFI, options=("-o", "IdentityFile=none", "-o", "PubkeyAuthentication=no"), check=False)
    blocked = ssh("true", ns="mobile2", host=WIFI, check=False)
    assert blocked.returncode, "sshd 가 거듭 틀린 기계를 막는다 (막지 않으면 이 시험은 아무것도 보지 못한다)"
    ssh("true")
    app.say("close")
    assert knock("laptop", WIFI, 8022) is None
    stop(daemon)


def test_logins(app):
    """비밀번호를 받는 서버는 허용했을 때만, 자격 없이 들이는 서버는 열지 않는다"""
    daemon = sshd(2222, "PasswordAuthentication=yes")
    until("포트", lambda: app.has(2222))
    assert app.say("open 2222 2222") == "port_now_password"
    assert app.say("open 2222 2222 password") == "ok"
    assert knock("laptop", WIFI, 2222).startswith("b'SSH-")
    app.say("close")
    stop(daemon)
    run("passwd", "-d", "ubuntu")
    daemon = sshd(2223, "PasswordAuthentication=yes", "PermitEmptyPasswords=yes")
    until("포트", lambda: app.has(2223))
    assert app.say("open 2223 2223 password") == "port_no_login"
    assert knock("laptop", WIFI, 2223) is None
    stop(daemon)


def test_again(app):
    """끊겼다 다시 붙기: 와이파이가 잠깐 끊김, 와이파이의 주소가 바뀜, sshd 가 다시 뜸, relay 가 다시 뜸"""
    global RELAY
    daemon = sshd(22, "PasswordAuthentication=no", "KbdInteractiveAuthentication=no")
    until("22", lambda: app.say("open 22 8022") == "ok")
    shell = subprocess.Popen(["ip", "netns", "exec", "laptop", "ssh", *SSH, "-p", "8022", f"ubuntu@{WIFI}", "cat"], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                             stderr=subprocess.DEVNULL, text=True, bufsize=1)

    def echo(word):
        shell.stdin.write(word + "\n")
        assert shell.stdout.readline() == word + "\n", "이어져 있던 셸이 끊김"

    echo("처음")
    run("ip", "link", "set", "wlan0", "down", ns="phone")
    time.sleep(3)
    run("ip", "link", "set", "wlan0", "up", ns="phone")
    echo("와이파이가 돌아옴")
    stop(daemon)
    until("문이 닫힘", lambda: knock("laptop", WIFI, 8022) is None)
    echo("sshd 가 다시 뜨는 중")
    daemon = sshd(22, "PasswordAuthentication=no", "KbdInteractiveAuthentication=no")
    until("다시 열림", lambda: "OPEN" in app.say("status"))
    ssh("true")
    echo("sshd 가 다시 뜸")

    # 먼저 지운다: 첫 주소를 지울 때 나머지도 함께 지우는 커널이 있다 (promote_secondaries)
    run("ip", "addr", "del", f"{WIFI}/24", "dev", "wlan0", ns="phone")
    run("ip", "addr", "add", f"{WIFI2}/24", "dev", "wlan0", ns="phone")
    ssh("true", host=WIFI2)
    run("ip", "addr", "del", f"{WIFI2}/24", "dev", "wlan0", ns="phone")
    run("ip", "addr", "add", f"{WIFI}/24", "dev", "wlan0", ns="phone")
    shell.kill()

    RELAY.kill()
    RELAY.wait()
    assert ssh("true", check=False).returncode, "relay 가 없는 동안"
    RELAY = relay()
    until("relay 가 다시 뜬 뒤", lambda: ssh("true", check=False).returncode == 0)
    stop(web(app, 3300))   # 새 포트도 다시 들린다
    app.say("close")
    stop(daemon)


KEY_ONLY = ("PasswordAuthentication=no", "KbdInteractiveAuthentication=no")


def anyone(port, user="ubuntu", ns="laptop", host=WIFI):
    """아무 자격 없이 로그인해 본다. (들어갔는지, ssh 의 말)"""
    p = run("ssh", *SSH, "-o", "IdentityFile=none", "-o", "PreferredAuthentications=none", "-p", str(port), f"{user}@{host}", "echo in", ns=ns, check=False)
    return p.stdout == "in\n", p.stderr.strip()


def test_mobile_v6(app):
    """핫스팟을 켜면 안드로이드는 모바일의 IPv6 를 핫스팟 쪽과 나눠 쓴다. 그 주소로 인터넷에서 들어오지 못한다"""
    run("ip", "link", "add", "swlan0", "type", "dummy", ns="phone")
    run("ip", "link", "set", "swlan0", "up", ns="phone")
    for ns, dev, address in (("phone", "rmnet_data0", "2001:db8:1::1/128"), ("phone", "swlan0", "2001:db8:1::77/64"), ("phone", "rmnet_data0", "fe80::a/64"),
                             ("mobile", "eth0", "2001:db8:9::9/64"), ("phone", "wlan0", "2001:db8:2::1/64"), ("laptop", "br0", "2001:db8:2::2/64"),
                             ("phone", "wlan0", "fe80::b/64"), ("phone", "tun0", "2001:db8:3::1/64"), ("laptop", "tun0", "2001:db8:3::2/64")):
        run("sysctl", "-qw", f"net.ipv6.conf.{dev}.disable_ipv6=0", ns=ns, check=False)
        run("ip", "-6", "addr", "add", address, "dev", dev, "nodad", ns=ns)
    run("ip", "-6", "route", "add", "2001:db8:1::/64", "via", "fe80::a", "dev", "eth0", ns="mobile")
    run("ip", "-6", "route", "add", "2001:db8:9::/64", "dev", "rmnet_data0", ns="phone")
    daemon = sshd(22, *KEY_ONLY)
    until("22", lambda: app.say("open 22 8022") == "ok")
    for host in ("2001:db8:1::1", "2001:db8:1::77", "fe80::a%eth0"):
        assert knock("mobile", host, 8022) == "b''", f"인터넷에서 {host} 로"
    assert knock("laptop", "2001:db8:2::1", 8022) == "b''", "와이파이의 IPv6 도 공유기가 막지 않으면 인터넷에서 닿는다"
    ssh("true", host="fe80::b%br0")
    ssh("true", host="2001:db8:3::1")
    app.say("close")
    stop(daemon)


def test_changed_login(app):
    """키만 받는 서버로 허용한 뒤 비밀번호를 받거나 그냥 들이게 바뀌면 다시 허용하기 전에는 들이지 않는다"""
    run("sh", "-c", "echo ubuntu:not-a-secret | chpasswd")
    slow, quick = lambda: until("닫힘", lambda: not app.has(2022)), lambda: None
    for name, wait in (("포트가 닫힌 것이 보임", slow), ("보이지 않을 만큼 빨리 다시 뜸. ssh.socket 이 포트를 쥔 우분투에서는 늘 이렇다", quick)):
        daemon = sshd(2022, *KEY_ONLY)
        until("2022", lambda: app.say("open 2022 8022") == "ok")
        ssh("true")
        daemon.kill()
        daemon.wait()
        wait()
        daemon = sshd(2022, "PasswordAuthentication=yes")
        until("앱이 새 서버를 앎", lambda: app.has(2022) or "OPEN" in app.say("status"))
        time.sleep(2)
        for _ in range(3):
            entered, said = anyone(8022)
            assert "password" not in said and not entered, f"{name}: {said}"
        assert "CHANGED" in app.say("status")
        assert app.say("open 2022 8022") == "port_now_password"
        assert app.say("open 2022 8022 password") == "ok"
        assert "password" in anyone(8022)[1], "다시 허용하면 연다"
        app.say("close")
        stop(daemon)
    # 들어와 있던 것도 끊는다
    daemon = sshd(2022, *KEY_ONLY)
    until("2022", lambda: app.say("open 2022 8022") == "ok")
    shell = subprocess.Popen(["ip", "netns", "exec", "laptop", "ssh", *SSH, "-p", "8022", f"ubuntu@{WIFI}", "echo in; cat"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    assert shell.stdout.readline() == "in\n"
    daemon.kill()
    daemon.wait()
    run("passwd", "-d", "ubuntu")
    daemon = sshd(2022, "PasswordAuthentication=yes", "PermitEmptyPasswords=yes")
    assert not anyone(8022)[0]
    until("닫힘", lambda: "ANYONE" in app.say("status"))
    assert knock("laptop", WIFI, 8022) is None
    until("들어와 있던 셸이 끊김", lambda: shell.poll() is not None, 5)
    run("sh", "-c", "echo ubuntu:not-a-secret | chpasswd")
    stop(daemon)
    daemon = sshd(2022, *KEY_ONLY)
    until("키만 받게 돌아오면 묻지 않고 다시 연다", lambda: "OPEN" in app.say("status"), 30)
    ssh("true")
    app.say("close")
    stop(daemon)


def test_other_server(app):
    """앱이 확인하는 서버와 잇는 서버가 같다. 다른 사용자의 빈 비밀번호도 본다"""
    run("passwd", "-d", "ubuntu")
    free = ("PasswordAuthentication=yes", "PermitEmptyPasswords=yes")
    good, bad = sshd(2300, *KEY_ONLY, "ListenAddress=::1"), sshd(2300, *free, "ListenAddress=127.0.0.1")
    time.sleep(3)
    said = app.say("open 2300 2300")
    assert said == "port_no_login" and not anyone(2300)[0], said
    stop(good)
    stop(bad)
    run("sh", "-c", "echo ubuntu:not-a-secret | chpasswd; useradd -m guest1; passwd -d guest1")
    with open("/tmp/match", "w") as f:
        f.write("PasswordAuthentication no\nKbdInteractiveAuthentication no\nMatch User guest1\n PasswordAuthentication yes\n PermitEmptyPasswords yes\n")
    daemon = sshd(2400, config="/tmp/match")
    time.sleep(3)
    said = app.say("open 2400 2400")
    assert said == "port_no_login" and not anyone(2400, "guest1")[0], said
    stop(daemon)
    run("userdel", "-r", "guest1", check=False)


def test_many_accounts(app):
    """비밀번호가 있는 계정이 많아도 들어온다. 다 볼 수 없게 많으면 열지 않는다"""
    def accounts(last):
        run("sh", "-c", f"for i in $(seq 1 {last}); do id many$i > /dev/null 2>&1 || useradd many$i; echo many$i:not-a-secret; done | chpasswd")

    daemon = sshd(22, *KEY_ONLY)
    accounts(19)
    until("22", lambda: app.say("open 22 8022") == "ok", 40)
    for _ in range(3):
        ssh("true")
    accounts(20)
    assert ssh("true", check=False).returncode != 0
    app.say("close")
    assert app.say("open 22 8022") != "ok"
    run("sh", "-c", "for i in $(seq 1 20); do userdel many$i; done")
    stop(daemon)


def test_revoked(app):
    """알림을 끄면 들어와 있던 셸도 끊긴다. 한 기계가 자리를 다 쥐지 못한다"""
    daemon = sshd(22, *KEY_ONLY, "MaxStartups=500:1:500")
    until("22", lambda: app.say("open 22 8022") == "ok")
    greedy = start("python3", "-c", f"import socket, time\nall = [socket.create_connection(({WIFI!r}, 8022)) for _ in range(80)]\ntime.sleep(600)", ns="mobile2", log="/tmp/hold.log")
    time.sleep(3)
    ssh("true")
    stop(greedy)
    until("놓음. sshd 도 인사만 하고 끊은 기계를 16초 막는다", lambda: ssh("true", ns="mobile2", check=False).returncode == 0, 40)
    shell = subprocess.Popen(["ip", "netns", "exec", "laptop", "ssh", *SSH, "-p", "8022", f"ubuntu@{WIFI}", "echo in; cat"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    assert shell.stdout.readline() == "in\n"
    app.say("notices off")
    until("문이 닫힘", lambda: knock("laptop", WIFI, 8022) is None)
    until("들어와 있던 셸이 끊김", lambda: shell.poll() is not None, 5)
    app.say("notices on")
    until("다시 열림", lambda: ssh("true", check=False).returncode == 0)
    app.say("close")
    stop(daemon)


def test_adbd(app):
    """우분투의 프로그램이 폰의 무선 디버깅인 척해도 앱이 붙지 않는다"""
    code = """
import socket, struct, sys
s = socket.create_server(('127.0.0.1', int(sys.argv[1])))
v = struct.unpack('<I', b'STLS')[0]
while True:
    c, _ = s.accept()
    c.recv(100)
    c.sendall(struct.pack('<6I', v, 0x01000000, 0, 0, 0, v ^ 0xffffffff))
    c.close()
"""
    real = start("python3", "-c", code, "44444", ns="phone", log="/tmp/adbd.log")
    fake = start("python3", "-c", code, "45555", ns="guest", log="/tmp/adbd.log")
    until("우분투의 45555", lambda: app.has(45555))
    said = app.say("adbd")
    assert said == "[44444]", said
    stop(fake)
    until("닫힘", lambda: not app.has(45555))
    late = start("python3", "-c", code, "45555", ns="phone", log="/tmp/adbd.log")
    assert app.say("adbd") == "[44444]", "막 닫은 번호는 한동안 믿지 않는다"
    stop(late)
    # 폰의 adbd 가 쓰던 번호를 우분투가 이어받지 못한다
    stop(real)
    heir = start("python3", "-c", code, "44444", ns="guest", log="/tmp/adbd.log")
    time.sleep(4)
    assert not app.has(44444) and knock("phone", "127.0.0.1", 44444) is None and app.say("adbd") == "[]"
    stop(heir)


def test_no_firewall(app):
    """우분투의 방화벽이 없으면 바깥에 열지 않고, 있던 것이 사라졌으면 다시 세운다"""
    daemon = sshd(22, *KEY_ONLY)
    until("22", lambda: app.has(22) or listens(22))
    time.sleep(3)
    table = lambda: "chain input" in run("nft", "list", "table", "inet", "pocketop", ns="guest", check=False).stdout
    run("nft", "flush", "ruleset", ns="guest")
    assert app.say("open 22 8022") == "ok" and table(), "다시 세운다"
    run("nft", "flush", "ruleset", ns="guest")
    ssh("true")
    assert table(), "밖에서 올 때도 본다"
    os.rename("/usr/sbin/nft", "/usr/sbin/nft.away")
    try:
        assert ssh("true", check=False).returncode, "방화벽을 볼 수 없다"
        until("문이 닫힘", lambda: knock("laptop", WIFI, 8022) is None)
        app.say("close")
        assert app.say("open 22 8022") == "port_no_firewall"
    finally:
        os.rename("/usr/sbin/nft.away", "/usr/sbin/nft")
    stop(daemon)


def test_firewall(app):
    """폰의 다른 앱이 우분투의 주소로 바로 붙지 못한다. 우분투가 밖으로 거는 것은 그대로다"""
    ip = "198.51.100.66"
    run("ip", "addr", "replace", f"{ip}/27", "dev", "eth0", ns="guest")
    page = web(app, 3000)
    run("nft", "flush", "ruleset", ns="guest")   # 앞의 시험에서 앱이 세웠다
    run("curl", "-sSf", "-m", "10", "-o", "/dev/null", f"http://{ip}:3000/", ns="phone")   # 막기 전에는 닿는다
    nft = ("nft", "-f", f"{HERE}/payload/net/firewall.nft")
    run(*nft, ns="guest")
    run(*nft, ns="guest")   # 두 번 읽어도 된다
    assert run("curl", "-s", "-m", "3", "-o", "/dev/null", f"http://{ip}:3000/", ns="phone", check=False).returncode == 28, "막혀야 한다"
    run("curl", "-sSf", "-o", "/dev/null", "http://localhost:3000/", ns="phone")
    out = web(app, 3100, "--bind", "198.51.100.65", ns="phone")
    run("curl", "-sSf", "-m", "10", "-o", "/dev/null", "http://198.51.100.65:3100/", ns="guest")
    run("ping", "-c", "1", "-W", "2", ip, ns="phone")
    stop(out)
    stop(page)
    run("ip", "addr", "flush", "dev", "eth0", ns="guest")


def test_new_network(app):
    """안드로이드가 가상 머신의 네트워크를 다른 주소로 다시 만들면 우분투가 새 주소를 받는다. 방화벽이 켜진 채로"""
    run(*("nft", "-f", f"{HERE}/payload/net/firewall.nft"), ns="guest")
    os.makedirs("/run/systemd/network", exist_ok=True)
    os.makedirs("/run/dbus", exist_ok=True)
    os.makedirs("/run/pocketop", exist_ok=True)
    with open("/run/systemd/network/80-pocketop.network", "w") as f:
        f.write("[Match]\nName=eth0\n[Network]\nDHCP=yes\n")
    subprocess.run(["dbus-daemon", "--system", "--fork"], check=True)

    def serve(net):
        """198.51.100.<net>/27 의 테더링. 첫 주소가 폰이다"""
        gw = f"198.51.100.{net + 1}"
        run("ip", "addr", "flush", "dev", "tap", ns="phone")
        run("ip", "addr", "add", f"{gw}/27", "dev", "tap", ns="phone")
        return start("dnsmasq", "-k", "-C", "/dev/null", "-i", "tap", "--bind-interfaces", "--except-interface=lo", "-F",
                     f"198.51.100.{net + 10},198.51.100.{net + 20},1h", "--no-resolv", "--no-hosts", "--leasefile-ro", ns="phone", log="/tmp/dnsmasq.log")

    def reaches(net):
        route = run("ip", "-4", "route", ns="guest").stdout
        return f"default via 198.51.100.{net + 1} dev eth0" in route and run("ping", "-c", "1", "-W", "1", "192.0.2.2", ns="guest", check=False).returncode == 0

    dhcp = serve(96)
    # networkd 는 udev 가 없는 줄 알아야(읽기 전용 /sys) 인터페이스를 기다리지 않고 잡는다
    networkd = start("sh", "-c", "mount -o remount,ro /sys; exec /usr/lib/systemd/systemd-networkd", ns="guest", log="/tmp/networkd.log")
    until("첫 주소", lambda: reaches(96), 30)
    check = f"{HERE}/payload/bin/pocketop-net-check"
    assert run(check, ns="guest").stdout == "", "멀쩡하면 건드리지 않는다"
    stop(dhcp)
    dhcp = serve(128)
    time.sleep(5)
    assert not reaches(128), "스스로 알아채면 이 프로그램이 필요 없다"
    said = run(check, ns="guest").stdout
    assert said.startswith("eth0: no answer from 198.51.100.97"), said
    until("새 주소", lambda: reaches(128), 30)
    stop(dhcp)
    stop(networkd)
    run("ip", "addr", "flush", "dev", "eth0", ns="guest")
    run("ip", "addr", "flush", "dev", "tap", ns="phone")
    run("ip", "addr", "add", "198.51.100.65/27", "dev", "tap", ns="phone")


def ask_name(name, kind, tcp=False, to="198.51.100.65"):
    """이름을 날로 묻는다. (잘렸는지, rcode, 답의 바이트, 걸린 초)"""
    code = f"""
import socket, struct, time
q = struct.pack('>6H', 0x4242, 0x100, 1, 0, 0, 0) + b''.join(bytes([len(p)]) + p for p in {name.encode()!r}.split(b'.')) + struct.pack('>BHH', 0, {kind}, 1)
t = time.monotonic()
if {tcp}:
    s = socket.create_connection(({to!r}, 53), 5)
    s.sendall(struct.pack('>H', len(q)) + q)
    f = s.makefile('rb')
    a = f.read(struct.unpack('>H', f.read(2))[0])
else:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.settimeout(8)
    s.connect(({to!r}, 53))   # 물은 곳에서 온 답만 받는다
    s.send(q)
    a = s.recv(65535)
assert a[:2] == q[:2]
print(bool(a[2] & 2), a[3] & 15, len(a), time.monotonic() - t)
"""
    tc, rcode, size, took = run("python3", "-c", code, ns="guest").stdout.split()
    return tc == "True", int(rcode), int(size), float(took)


def test_vpn(app):
    """폰에 VPN 이 켜진 동안 우분투가 거는 것이 앱을 거쳐 VPN 으로 가고, 나머지는 새지 않고 막힌다"""
    global RELAY
    run("ip", "addr", "replace", "198.51.100.66/27", "dev", "eth0", ns="guest")
    run("ip", "route", "replace", "default", "via", "198.51.100.65", ns="guest")
    run("nft", "add table inet seen; add chain inet seen f { type filter hook forward priority 0; }; add rule inet seen f iifname tap counter", ns="phone")

    def leaked():
        """우분투에서 테더링으로 바로 나간 패킷의 수. 읽으면 0 부터 다시 센다"""
        return int(re.search(r"packets (\d+)", run("nft", "reset", "rules", "table", "inet", "seen", ns="phone").stdout)[1])

    def get(host, port, *options, ns="guest"):
        """(curl 의 끝, 걸린 초)"""
        t = time.monotonic()
        code = run("curl", "-sSf", "-m", "10", "-o", "/tmp/got", *options, f"http://{host}:{port}/big", ns=ns, check=False).returncode
        return code, time.monotonic() - t

    def whole():
        with open("/tmp/got", "rb") as f:
            return f.read() == big

    big = os.urandom(5 << 20)
    with open("/tmp/web/big", "wb") as f:
        f.write(big)
    far, near = web(app, 3200, "--bind", FAR, ns="laptop"), web(app, 3201, "--bind", "192.0.2.2", ns="laptop")
    own = web(app, 3202, ns="phone")
    os.makedirs("/etc/netns/guest", exist_ok=True)
    with open("/etc/netns/guest/resolv.conf", "w") as f:
        f.write("nameserver 198.51.100.65\n")   # 안드로이드가 DHCP 로 주는 것은 게이트웨이다. 여기서는 아무도 듣지 않는다
    names = start("dnsmasq", "-k", "-C", "/dev/null", "--no-resolv", "--no-hosts", f"--listen-address={FAR}", "--bind-interfaces", f"--host-record=vpn.example.com,{FAR}", f"--host-record=two.example.com,{FAR},2001:db8:77::1",
                  "--txt-record=big.example.com," + ",".join(["x" * 200] * 6), "--local=/example.com/", ns="laptop", log="/tmp/dnsmasq.log")
    until("이름 서버", lambda: listens(53, "laptop"))
    # 도커의 컨테이너처럼 우분투 안쪽에 있는 것
    run("ip", "netns", "add", "box")
    run("ip", "link", "set", "lo", "up", ns="box")
    link("guest", "docker0", "203.0.113.65/27", "box", "eth0", "203.0.113.66/27")
    run("ip", "route", "add", "default", "via", "203.0.113.65", ns="box")
    run("sh", "-c", "mount -o remount,rw /proc/sys && echo 1 > /proc/sys/net/ipv4/ip_forward", ns="guest")
    run("nft", "add table ip nat; add chain ip nat post { type nat hook postrouting priority 100; }; add rule ip nat post ip saddr 203.0.113.64/27 oifname eth0 masquerade", ns="guest")

    run("nft", "add chain ip nat out { type nat hook output priority -100; }", ns="guest")   # 도커가 두는 것. 규칙을 지워도 NAT 가 남는다
    echo = start("python3", "-c", """
import select, socket
at = [(a, p) for a in ('%s', '192.0.2.2') for p in (5000, 5001, *range(6000, 6400))]
all = [socket.socket(socket.AF_INET, socket.SOCK_DGRAM) for _ in at]
for s, a in zip(all, at): s.bind(a)
while True:
    for s in select.select(all, [], [])[0]:
        b, a = s.recvfrom(65535)
        host, port = s.getsockname()
        for _ in range(20 if port == 5001 else 1): s.sendto(host.encode() + b' ' + b, a)
""" % FAR, ns="laptop", log="/tmp/echo.log")
    # 말 하나를 한 곳에 보내고 돌아온 것과 온 곳을 말한다. 답은 정말 받은 쪽의 이름으로 시작한다. 소켓은 끝까지 하나다
    talker = start("python3", "-uc", """
import socket, sys
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
s.settimeout(2)
for line in sys.stdin:
    to, size = line.split()
    b = to.encode() + b'x' * int(size)
    try:
        s.sendto(b, (to, 5000))
        while True:
            got, at = s.recvfrom(65535)
            if got.endswith(b): break
        print(at[0] + ':' + str(at[1]) if got == to.encode() + b' ' + b else 'wrong ' + got.split()[0].decode())
    except OSError as e:
        print('no')
""", ns="guest", log="/tmp/talk.log", stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)

    def talk(to, size=10):
        talker.stdin.write(f"{to} {size}\n")
        return talker.stdout.readline().strip() == f"{to}:5000"

    def hold(host):
        """이어 두는 연결. 끊기면 끝난다"""
        p = start("python3", "-uc", f"""
import socket
s = socket.create_connection(({host!r}, 2200), 5)
s.recv(100)
print('open')
try:
    print('ended' if s.recv(1) == b'' else 'data')
except OSError as e:
    print(type(e).__name__)
""", ns="guest", log="/tmp/hold.log", stdout=subprocess.PIPE, text=True)
        assert p.stdout.readline() == "open\n"
        return p

    daemon = sshd(2200, "PasswordAuthentication=no", ns="laptop")
    until("되울리는 서버", lambda: talk("192.0.2.2"))
    assert not talk(FAR)
    before = hold("192.0.2.2")

    # 바로 나가는 길: 와이파이에는 닿고 VPN 안에는 닿지 않는다
    assert get("192.0.2.2", 3201)[0] == 0 and whole()
    assert get("192.0.2.2", 3201, ns="box")[0] == 0
    assert get(FAR, 3200, "-m", "3")[0] != 0, "바로 닿으면 이 시험은 아무것도 보지 못한다"
    leaked()

    # 부팅 때: 앱이 말할 때까지 아무 데도
    run(os.environ["RELAY"], "hold", ns="guest")
    before.stdout.close()
    before.kill()   # 막힌 뒤에 끊겼는지는 아래에서 다른 것으로 본다
    for ns in ("guest", "box"):
        code, took = get("192.0.2.2", 3201, ns=ns)
        assert code == 7 and took < 1, f"{ns}: 막힌 것을 바로 안다 ({code}, {took:.1f}초)"
    RELAY.kill()
    RELAY.wait()
    RELAY = relay()
    run("nft", "delete", "table", "inet", "pocketop_out", ns="guest")
    until("앱이 말하기 전에도 다시 선 규칙", lambda: run("nft", "list", "table", "inet", "pocketop_out", ns="guest", check=False).returncode == 0)
    # pocketop-install 의 no_way 가 이 글로 까닭을 가린다
    table = lambda: run("nft", "list", "table", "inet", "pocketop_out", ns="guest").stdout
    assert 'comment "held"' in table() and "redirect" not in table()
    leaked()
    assert get("192.0.2.2", 3201)[0] == 7
    assert leaked() == 0

    assert app.say("way app 4") == "ok"
    for ns in ("guest", "box"):
        assert get(FAR, 3200, ns=ns)[0] == 0 and whole(), f"{ns}: VPN 안의 컴퓨터"
        assert get("192.0.2.2", 3201, ns=ns)[0] == 0 and whole(), f"{ns}: 와이파이의 컴퓨터"
    assert get("vpn.example.com", 3200)[0] == 0 and whole(), "VPN 의 이름"

    # 우분투의 무엇이 규칙을 모두 비워도 막은 것이 돌아온다
    leaked()
    for _ in range(3):
        run("nft", "delete", "table", "inet", "pocketop_out", ns="guest")
        until("다시 선 규칙", lambda: run("nft", "list", "table", "inet", "pocketop_out", ns="guest", check=False).returncode == 0)
        assert get(FAR, 3200)[0] == 0 and whole()
        assert get("192.0.2.2", 3201)[0] == 0 and whole()
    assert leaked() == 0
    truncated, _, size, _ = ask_name("big.example.com", 16)
    assert truncated and size <= 512, "UDP 에 들어가지 않는 답"
    truncated, _, size, _ = ask_name("big.example.com", 16, tcp=True)
    assert not truncated and size > 1200
    sent = subprocess.run(["ip", "netns", "exec", "guest", "ssh", *SSH, "-p", "2200", f"ubuntu@{FAR}", "cat"], input=big, capture_output=True, timeout=60)
    assert sent.stdout == big, "5MB 가 갔다 온다"
    for host, port in ((FAR, 3999), ("192.0.2.2", 3999)):
        code, took = get(host, port)
        assert code in (7, 56) and took < 1, f"없는 서버는 바로 안 된다고 한다 ({code}, {took:.1f}초)"
    run("ip", "-6", "addr", "add", "2001:db8::2/64", "dev", "eth0", "nodad", ns="guest")
    run("ip", "-6", "route", "add", "default", "via", "2001:db8::1", ns="guest")
    code, took = get("[2001:db8:1::1]", 80)
    assert code == 7 and took < 1, f"VPN 에 없는 IPv6 는 바로 안 된다고 한다 ({code}, {took:.1f}초)"
    # 두 주소를 가진 이름. 나갈 수 없는 IPv6 를 받아들였다가 끊으면 프로그램이 IPv4 로 넘어가지 않는다
    assert get("two.example.com", 3200)[0] == 0 and whole(), "IPv6 도 가진 이름"
    # 앱이 나갈 수 있는 쪽을 커널에 묻는다: IPv4 만, 둘 다, VPN 이 IPv6 를 막음, IPv6 뿐인 모바일, 그 위의 464xlat
    def reaches(want, *change):
        run("ip", *change, ns="phone")
        assert app.say("reaches") == want + "-", f"{' '.join(change)} 뒤에 나갈 수 있는 쪽"

    reaches("4", "route", "add", "default", "via", "192.0.2.2")
    run("ip", "-6", "addr", "add", "2001:db8:5::2/64", "dev", "wlan0", "nodad", ns="phone")
    reaches("46", "-6", "route", "add", "default", "via", "fe80::a", "dev", "wlan0", "metric", "1024")
    reaches("4", "-6", "route", "add", "unreachable", "default", "metric", "10")
    run("ip", "-6", "route", "del", "unreachable", "default", "metric", "10", ns="phone")
    reaches("6", "route", "del", "default")
    run("ip", "link", "add", "v4-wlan0", "type", "dummy", ns="phone")
    run("ip", "addr", "add", "203.0.113.250/32", "dev", "v4-wlan0", ns="phone")
    run("ip", "link", "set", "v4-wlan0", "up", ns="phone")
    reaches("46", "route", "add", "default", "dev", "v4-wlan0")
    run("ip", "link", "del", "v4-wlan0", ns="phone")
    run("ip", "-6", "route", "del", "default", ns="phone")
    run("ip", "-6", "addr", "del", "2001:db8:5::2/64", "dev", "wlan0", ns="phone")
    # UDP: 길이 바뀌기 전부터 쓰던 소켓 하나로 두 곳에
    for size in (10, 0, 1400, 9000):
        assert talk(FAR, size) and talk("192.0.2.2", size), f"UDP {size}바이트"
    assert not talk(WIFI), "폰 자신"
    # 길을 다시 전하거나 규칙이 다시 서도 소켓 하나로 두 곳에 보내던 것이 뒤바뀌지 않는다
    for how in ("push app 46", "push app 4", "규칙을 비움"):
        if how.startswith("push"):
            assert app.say(how) == "ok"
        else:
            run("nft", "delete", "table", "inet", "pocketop_out", ns="guest")
            until("다시 선 규칙", lambda: run("nft", "list", "table", "inet", "pocketop_out", ns="guest", check=False).returncode == 0)
            time.sleep(0.5)
        for to in ("192.0.2.2", FAR) * 2:
            assert talk(to), f"{how}: {to}"
    # 길이 바뀌는 순간 밀려 있던 답이 다른 상대에게서 온 것처럼 닿지 않는다. 답마다 스무 번씩 보내 밀리게 한다
    flood = start("python3", "-c", f"""
import socket, time
all = [socket.socket(socket.AF_INET, socket.SOCK_DGRAM) for _ in range(4)]
got = wrong = i = 0
end = time.time() + 8
while time.time() < end:
    i += 1
    for s in all:
        to = ('{FAR}', '192.0.2.2')[i % 2]
        try: s.sendto(b'x' * 400, (to, 5001))
        except OSError: pass
        try:
            while True:
                b, a = s.recvfrom(9999, socket.MSG_DONTWAIT)
                got += 1
                wrong += b.split()[0].decode() != a[0]
        except OSError: pass
    time.sleep(0.002)
print(got, wrong)
""", ns="guest", log="/tmp/flood.log", stdout=subprocess.PIPE, text=True)
    turn = 0
    while flood.poll() is None:
        turn += 1
        if turn % 3:
            assert app.say(("push app 46", "push app 4")[turn % 2]) == "ok"
        else:
            run("nft", "delete", "table", "inet", "pocketop_out", ns="guest", check=False)
        time.sleep(0.2)
    assert app.say("push app 4") == "ok"
    got, wrong = map(int, flood.stdout.read().split())
    assert got > 1000 and not wrong, f"답 {got}개 가운데 {wrong}개가 다른 상대의 이름으로 왔다"
    until("다시 선 규칙", lambda: run("nft", "list", "table", "inet", "pocketop_out", ns="guest", check=False).returncode == 0)
    # 한 프로그램이 둘 수 있는 것보다 많은 곳과 쉬지 않고 주고받는다: 소켓 하나로 (토런트), 곳마다 소켓 하나로. 쓰던 통화와 이름 찾기가 되고, 그 프로그램도 멎지 않는다
    ntp = "import socket; s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.settimeout(1); s.connect(('%s', 5000)); s.send(b'box'); assert s.recv(99).endswith(b'box')" % FAR
    for sockets in (1, 400):
        assert talk("192.0.2.2") and talk(FAR)
        crowd = start("python3", "-c", f"""
import collections, socket, time
all = [socket.socket(socket.AF_INET, socket.SOCK_DGRAM) for _ in range({sockets})]
for s in all: s.setblocking(False)
got = collections.Counter()
begin = time.time()
while time.time() < begin + 12:
    for i in range(400):
        s = all[i % {sockets}]
        try: s.sendto(b'x' * 100, ('{FAR}', 6000 + i))
        except OSError: pass
        try:
            while True:
                a = s.recvfrom(999)[1]
                if time.time() > begin + 4: got[a] += 1
        except OSError: pass
        time.sleep(0.0005)
print(sum(n > 5 for n in got.values()))
""", ns="guest", log="/tmp/crowd.log", stdout=subprocess.PIPE, text=True)
        for _ in range(8):   # 통화는 쉬지 않는다
            assert talk("192.0.2.2") and talk(FAR), f"소켓 {sockets}개로 자리가 차는 동안 쓰던 UDP"
            time.sleep(0.5)
        for _ in range(10):
            assert talk("192.0.2.2") and talk(FAR), f"소켓 {sockets}개가 400곳에 보내는 동안 쓰던 UDP"
            assert ask_name("vpn.example.com", 1)[1] == 0
            if sockets == 1:
                run("python3", "-c", ntp, ns="guest")   # 새로 켠 것도
            time.sleep(0.3)
        assert crowd.poll() is None
        many = int(crowd.communicate(timeout=20)[0])
        assert many > 200, f"소켓 {sockets}개로 400곳에 보내 {many}곳만 이어졌다"
    until("조용해진 것의 자리", lambda: run("python3", "-c", ntp, ns="guest", check=False).returncode == 0, 8)
    # 일부만 맡는 VPN 이 켜진 채 밑의 와이파이가 바뀐다. 쓰던 소켓이 새 주소로 이어진다
    run("ip", "addr", "del", f"{WIFI}/24", "dev", "wlan0", ns="phone")
    run("ip", "addr", "add", "192.0.2.50/24", "dev", "wlan0", ns="phone")
    until("와이파이가 바뀐 뒤의 UDP", lambda: talk("192.0.2.2"), 8)
    assert talk(FAR)
    run("ip", "addr", "del", "192.0.2.50/24", "dev", "wlan0", ns="phone")
    run("ip", "addr", "add", f"{WIFI}/24", "dev", "wlan0", ns="phone")
    until("와이파이가 돌아온 뒤의 UDP", lambda: talk("192.0.2.2"), 8)
    run("python3", "-c", ntp, ns="box")
    six = "import socket; s = socket.socket(socket.AF_INET6, socket.SOCK_DGRAM); s.settimeout(3); s.connect(('2001:db8:1::1', 5000)); s.send(b'x'); s.recv(9)"
    assert "timed out" not in (said := run("python3", "-c", six, ns="guest", check=False).stderr) and "Error" in said, f"바로 안 된다고 한다: {said}"
    run("ping", "-c", "1", "-W", "1", "192.0.2.2", ns="guest", check=False)
    assert run("ping", "-t", "1", "-c", "1", "-W", "2", "198.51.100.65", ns="guest"), "pocketop-net-check 의 ping"
    # 폰 자신
    for host in (WIFI, "198.51.100.65", VPN):
        assert knock("phone", host, 3202) is not None and get(host, 3202)[0] in (7, 56), f"{host}: 폰의 다른 앱"
    for to in ("127.0.0.1", "::1", "::ffff:127.0.0.1", "0.0.0.0", "localhost"):
        said = run("sh", "-c", f"""printf '{{"to":"{to}","port":3202}}\\n' | {os.environ["RELAY"]} call net""", ns="guest").stdout
        assert said.startswith('{"ok":false'), f"{to}: {said[:60]}"
    assert run("curl", "-s", "-m", "3", "http://127.0.0.1:970/", ns="guest", check=False).returncode, "돌리는 자리로 바로 붙은 것"
    assert leaked() == 0, "바로 나간 것이 있다"

    # 앱이 죽었다가 돌아온다. 그동안 새지 않는다
    assert app.say("gone") == "ok"
    assert get(FAR, 3200)[0] != 0
    RELAY.kill()
    RELAY.wait()
    assert get("192.0.2.2", 3201)[0] != 0
    RELAY = relay()
    assert get("192.0.2.2", 3201)[0] != 0
    assert leaked() == 0
    assert app.say("way app 4") == "ok"
    assert get("vpn.example.com", 3200)[0] == 0

    # VPN 을 끈다. 그 길로 이어 둔 것은 끊긴 줄 바로 알고, 쓰던 UDP 소켓은 새 길로 간다
    assert talk(FAR)
    held = hold(FAR)
    assert app.say("way direct -") == "ok"
    assert held.communicate(timeout=5)[0] == "ConnectionResetError\n"
    assert talk("192.0.2.2") and not talk(FAR)
    # 다시 켠다. 바로 나가던 것은 끊긴다
    held = hold("192.0.2.2")
    leaked()
    assert app.say("way app 4") == "ok"
    assert talk(FAR) and talk("192.0.2.2")
    assert leaked() == 0
    held.kill()
    # 켜졌다는 것만 듣고 앱이 아직 받을 채비를 하지 못했다: 그사이에 건 것은 새지도 실패하지도 않고 기다린다
    assert app.say("way direct -") == "ok" and app.say("gone") == "ok"
    leaked()
    assert app.say("push app 46") == "ok"
    early = [start("curl", "-sSf", "-m", "10", "-o", "/dev/null", f"http://{to}/big", ns="guest", log="/tmp/early.log") for to in (f"{FAR}:3200", "192.0.2.2:3201", "vpn.example.com:3200")]
    time.sleep(1)
    assert [p.poll() for p in early] == [None] * 3
    assert app.say("way app 4") == "ok"
    assert [p.wait(9) for p in early] == [0] * 3
    assert leaked() == 0
    assert app.say("way direct -") == "ok"
    stop(daemon)
    stop(echo)
    talker.kill()
    assert get("192.0.2.2", 3201)[0] == 0 and whole() and leaked() > 5
    for p in (far, near, own, names):
        stop(p)
    run("ip", "addr", "flush", "dev", "eth0", ns="guest")
    run("ip", "route", "flush", "default", ns="guest", check=False)


def setup():
    os.makedirs("/run/pocketop", exist_ok=True)
    for name in ("bin", "net"):
        os.symlink(f"{HERE}/payload/{name}", f"/run/pocketop/{name}")
    for ns in ("guest", "phone", "laptop", "mobile", "mobile2"):
        run("ip", "netns", "add", ns)
        run("ip", "link", "set", "lo", "up", ns=ns)
    link("phone", "vs", "203.0.113.33/27", "guest", "vsock0", "203.0.113.34/27")
    link("phone", "tap", "198.51.100.65/27", "guest", "eth0", None)
    # 와이파이에 두 기계: 폰 쪽에 다리를 두면 wlan0 이 이름을 잃으므로 노트북 쪽에 둔다
    run("ip", "link", "add", "wlan0", "netns", "phone", "type", "veth", "peer", "name", "air0", "netns", "laptop")
    run("ip", "link", "add", "sta0", "netns", "mobile2", "type", "veth", "peer", "name", "air1", "netns", "laptop")
    run("ip", "link", "add", "br0", "type", "bridge", ns="laptop")
    for name in ("air0", "air1"):
        run("ip", "link", "set", name, "master", "br0", "up", ns="laptop")
    run("ip", "addr", "add", "192.0.2.2/24", "dev", "br0", ns="laptop")
    run("ip", "link", "set", "br0", "up", ns="laptop")
    run("ip", "addr", "add", f"{WIFI}/24", "dev", "wlan0", ns="phone")
    run("ip", "link", "set", "wlan0", "up", ns="phone")
    run("ip", "addr", "add", "192.0.2.3/24", "dev", "sta0", ns="mobile2")
    run("ip", "link", "set", "sta0", "up", ns="mobile2")
    link("phone", "tun0", f"{VPN}/27", "laptop", "tun0", "198.51.100.2/27")
    link("phone", "rmnet_data0", f"{MOBILE}/27", "mobile", "eth0", "203.0.113.2/27")
    # 폰의 테더링: 우분투의 것을 와이파이로 내보낸다
    run("sh", "-c", "mount -o remount,rw /proc/sys && echo 1 > /proc/sys/net/ipv4/ip_forward", ns="phone")
    run("nft", "add table ip nat; add chain ip nat post { type nat hook postrouting priority 100; }; add rule ip nat post oifname wlan0 masquerade", ns="phone")
    run("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", "/tmp/key")
    run("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", "/tmp/host")
    run("cp", "/tmp/key.pub", "/tmp/authorized")
    run("chmod", "644", "/tmp/authorized")
    os.makedirs("/tmp/web", exist_ok=True)
    os.makedirs("/run/sshd", exist_ok=True)
    os.makedirs("/run/pocketop", exist_ok=True)


def build():
    """앱의 코드를 그대로 짓는다. 안드로이드의 껍데기는 host/ 의 것뿐이다"""
    names = set()
    for source in glob.glob(f"{SRC}/avf/java/{PKG}/net/*.java") + glob.glob(f"{SRC}/avf/java/{PKG}/relay/*.java"):
        with open(source, encoding="utf-8") as f:
            names |= set(re.findall(r"R\.string\.(\w+)", f.read()))
    os.makedirs(f"/tmp/gen/{PKG}")
    with open(f"/tmp/gen/{PKG}/R.java", "w", encoding="utf-8") as f:
        f.write("package io.github.gjaku1031.pocketop;\npublic final class R { public static final class string {\n"
                + "".join(f'public static final String {n} = "{n}";\n' for n in sorted(names)) + "} }\n")
    run("javac", "-encoding", "UTF-8", "-proc:none", "-nowarn", "-d", "/tmp/classes", "-cp", "/usr/share/java/json-android.jar",
        "-sourcepath", f"{HERE}/test/host:/tmp/gen:{SRC}/avf/java:{SRC}/testAvf/java:{SRC}/main/java", f"{HERE}/test/host/{PKG}/net/Bench.java")


def main():
    global RELAY
    build()
    setup()
    RELAY = relay()
    app = App()
    tests = {n[5:]: f for n, f in globals().items() if n.startswith("test_")}
    for name in sys.argv[1:] or tests:
        t = time.monotonic()
        try:
            tests[name](app)
        except BaseException:
            for log in ("app", "relay", "sshd", "networkd", "dnsmasq"):
                if os.path.exists(f"/tmp/{log}.log"):
                    print(f"---- {log}", subprocess.run(["tail", "-25", f"/tmp/{log}.log"], capture_output=True, text=True).stdout, sep="\n")
            print(f"실패: {name}")
            raise
        print(f"통과: {name} ({time.monotonic() - t:.0f}초): {tests[name].__doc__}")


main()
