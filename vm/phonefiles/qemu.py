#!/usr/bin/env python3
"""폰의 파일을 진짜 우분투의 커널에 붙여 본다. test.sh qemu 가 docker 안에서 돌린다.

앱의 진짜 서버를 프로세스 하나로 띄운다(:files 노릇). 이 파일은 :vm 노릇이다: vsock 을 걸어 fd 만 넘기고, 제어로 붙이라고 한다.
단계 (없으면 모두):
  backup    폰의 파일을 볼 수 없을 때 rsync --delete 가 백업을 지우지 않는지: 붙기 전, 뗀 뒤, 꺼짐, 서버가 죽음. root 로도
  initrd    우분투로 넘어가기 전의 relay 가 거절하는지. 억지로 붙었을 때는 vm/system/test 가 본다
  files     이름, 복사, 이름 바꾸기, 큰 파일, 밖으로 나가기, 폰 쪽에서 바뀐 것
  programs  git, rsync, tar, zip, sqlite, vim 이 그대로 되는지
  save      임시로 쓰고 이름 바꾸기: 폰에서 보면 늘 옛것 아니면 새것인지
  switch    끄고 켜기
  full      폰의 자리가 없을 때. 쓴 것을 모아 두었다가 닫을 때에야 말하는 저장소(폰의 FUSE 가 그렇다)에서도
  kill      서버가 죽었을 때와 다시 붙은 뒤
  speed     사진 폴더와 큰 파일에 드는 요청의 수와 시간. 에뮬레이션이라 시간은 서로 견주는 데만 쓴다
  fragment  게스트의 메모리가 조각났을 때 큰 덩어리의 읽기와 쓰기
  poweroff  끄는 데 걸리는 시간: 붙은 채, 서버가 죽은 채, 붙이지 않은 채
"""
import hashlib
import json
import os
import re
import shutil
import signal
import socket
import struct
import subprocess
import sys
import threading
import time
import unicodedata

CID = 50000 + os.getpid() % 10000 + int(time.time()) % 5000
CONTROL, OPEN, PHONE = 7000, 7003, 7005
WORK, SHARED, SMALL, LAZY, ON = "/work", "/phone", "/small", "/tmp/lazy", "/work/on"
OPTIONS = re.search(r'OPTIONS = "([^"]+)"', open("/PhoneMount.java").read())[1]   # 앱이 쓰는 그 값
failed = 0


def check(what, ok, detail=""):
    global failed
    failed += not ok
    print(f"{'ok  ' if ok else 'FAIL'} {what}  {detail}".rstrip(), flush=True)


class Link:
    def __init__(self, port, timeout=600):
        self.s = socket.socket(socket.AF_VSOCK, socket.SOCK_STREAM)
        self.s.settimeout(timeout)
        self.s.connect((CID, port))
        self.buf = b""

    def exactly(self, n):
        while len(self.buf) < n:
            got = self.s.recv(65536)
            if not got:
                raise EOFError("closed")
            self.buf += got
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def line(self):
        out = b""
        while not out.endswith(b"\n"):
            out += self.exactly(1)
        return json.loads(out)

    def say(self, **o):
        self.s.sendall(json.dumps(o).encode() + b"\n")


class Job:
    """게스트의 프로그램 하나"""

    def __init__(self, script, user="ubuntu", cwd=None):
        self.l = Link(OPEN)
        if cwd:
            script = f"cd {cwd} || exit 99\n{script}"
        self.l.say(open="run", argv=["bash", "-c", script], user=user)
        r = self.l.line()
        if not r["ok"]:
            raise RuntimeError(r)
        self.out = b""
        self.code = None

    def step(self):
        kind, n = struct.unpack("<BI", self.l.exactly(5))
        body = self.l.exactly(n)
        if kind in (1, 2):
            self.out += body
        if kind == 5:
            self.code = struct.unpack("<iB", body)[0]
            self.l.s.close()

    def until(self, want):
        while want not in self.out:
            self.step()
        return self

    def end(self, timeout=600):
        self.l.s.settimeout(timeout)
        while self.code is None:
            self.step()
        return self

    def type(self, text):
        self.l.s.sendall(struct.pack("<BI", 0, len(text)) + text)


def sh(script, user="ubuntu", cwd="/mnt/phone"):
    j = Job(script, user, cwd).end()
    return j.code, j.out.decode(errors="replace").strip()


def good(what, script, want=None, **k):
    code, out = sh(script, **k)
    check(what, code == 0 and (want is None or out == want), "" if code == 0 and (want is None or out == want) else f"exit {code}: {out[-400:]}")
    return out


class Server:
    def __init__(self, folder=SHARED):
        l = Link(PHONE)
        self.log = open(f"{WORK}/server.log", "ab")
        self.p = subprocess.Popen(
            ["java", "-Xmx256m", "--enable-native-access=ALL-UNNAMED", "--add-opens", "java.base/java.io=ALL-UNNAMED", "-cp", "/classes",
             "io.github.gjaku1031.pocketop.phonefiles.Host", folder, str(l.s.fileno()), ON],
            pass_fds=[l.s.fileno()], stdout=self.log, stderr=self.log)
        l.s.close()

    def kill(self):
        self.p.kill()
        self.p.wait()


class Machine:
    def __init__(self, name, initrd=None):
        self.console = f"{WORK}/console-{name}"
        disk = f"{WORK}/disk.img"
        if not os.path.exists(disk):
            subprocess.run(["cp", "--sparse=always", "/guest.img", disk], check=True)
            os.chmod(disk, 0o600)
            subprocess.run(["debugfs", "-w", "-f", "-", disk], check=True, capture_output=True,
                           input=b"write /vm/relay/out/arm64/pocketop-relay /usr/bin/pocketop-relay\nsif /usr/bin/pocketop-relay mode 0100755\n")
        started = time.time()
        self.p = subprocess.Popen(
            ["qemu-system-aarch64", "-M", "virt,gic-version=3", "-cpu", "max,pauth-impdef=on", "-smp", "2", "-m", "1G", "-kernel", "/Image",
             "-append", "root=/dev/vda rw console=ttyAMA0 panic=-1 systemd.getty_auto=no", "-nodefaults", "-display", "none", "-no-reboot",
             "-serial", f"file:{self.console}", "-drive", f"file={disk},format=raw,if=none,id=d", "-device", "virtio-blk-pci,drive=d",
             "-device", f"vhost-vsock-pci,guest-cid={CID}"] + (["-initrd", initrd] if initrd else []))
        while True:
            try:
                self.c = Link(CONTROL)
                self.hello = self.c.line()["hello"]
                break
            except (OSError, EOFError):
                if self.p.poll() is not None or time.time() - started > 600:
                    raise SystemExit("guest did not answer:\n" + open(self.console, errors="replace").read()[-3000:])
                time.sleep(0.5)
        self.c.say(hello={"proto": 1, "app": "qemu"})
        self.ask(do="time", ms=int(time.time() * 1000))
        if not self.hello["ubuntu"]:
            return
        # 켜는 일이 끝난 뒤에 재야 끄는 시간이 켜는 일과 섞이지 않는다
        sh("for i in $(seq 300); do case $(systemctl is-system-running) in running|degraded) exit;; esac; sleep 1; done", "root", "/")
        print(f"     up after {time.time() - started:.0f} s", flush=True)

    def ask(self, **q):
        self.c.say(id=1, **q)
        while True:
            r = self.c.line()
            if r.get("id") == 1:
                return r

    def mount(self, server=None, options=OPTIONS, path="/mnt/phone"):
        s = server or Server()
        r = self.ask(do="mount", options=options, path=path)
        if not r["ok"]:
            raise SystemExit(f"mount: {r}\n" + open(f"{WORK}/server.log").read()[-3000:])
        return s

    def off(self):
        t = time.time()
        self.ask(do="poweroff")
        self.p.wait(600)
        return time.time() - t


def phone(name):
    return os.path.join(SHARED, name)


def put(name, data):
    os.makedirs(os.path.dirname(phone(name)), exist_ok=True)
    with open(phone(name), "wb") as f:
        f.write(data)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def pack(name, init):
    root = f"{WORK}/{name}"
    os.makedirs(f"{root}/bin")
    for f in ("/usr/bin/busybox", "/vm/relay/out/arm64/pocketop-relay"):
        shutil.copy(f, f"{root}/bin/")
    with open(f"{root}/init", "w") as f:
        f.write(init)
    os.chmod(f"{root}/init", 0o755)
    names = subprocess.run(["find", "."], cwd=root, check=True, capture_output=True).stdout
    with open(f"{root}.cpio", "wb") as f:
        subprocess.run(["cpio", "-o", "-H", "newc", "--quiet", "--owner=0:0"], cwd=root, input=names, stdout=f, check=True)
    return f"{root}.cpio"


def initrd():
    """폰의 사진이 initrd 에 붙어 있으면 안 된다: initrd 는 제 뿌리의 파일을 모두 지우며 우분투로 넘어간다"""
    m = Machine("initrd", pack("initrd", open("/vm/relay/qemu/init").read()))
    check("the relay in an initrd says it is not Ubuntu", m.hello["ubuntu"] is False, m.hello)
    s = Server()
    r = m.ask(do="mount", options=OPTIONS)
    check("and refuses to mount the phone", not r["ok"] and "not started" in r["message"], r)
    m.p.kill()
    m.p.wait()
    s.p.wait(30)


def files(m):
    nfc = "한글 이름 é.txt"
    nfd = unicodedata.normalize("NFD", nfc)
    put(f"이름/{nfc}", b"nfc")
    put(f"이름/{nfd}", b"nfd")
    put("이름/😀 [a]'\"$.txt", b"emoji")
    code, out = sh("ls -b 이름 | wc -l; cat '이름/" + nfc + "' '이름/" + nfd + "'")
    check("two spellings of one Hangul name stay two files", code == 0 and out == "3\nnfcnfd", out)
    good("made in Ubuntu", "echo 안녕 > '이름/새 파일.txt'; mkdir -p 이름/폴더/속; touch 이름/폴더/속/x")
    check("and seen on the phone", open(phone("이름/새 파일.txt")).read() == "안녕\n" and os.path.exists(phone("이름/폴더/속/x")))
    good("a name of 255 bytes, not 256", "n=$(printf 'a%.0s' $(seq 255)); touch $n && ! touch ${n}b 2>/dev/null && rm $n")

    big = os.urandom(1 << 20) * 200
    put("big", big)
    good("a 200 MB file copies out and back", "cp big ~/big && cp ~/big back && cmp big back && rm ~/big && sha256sum < back", sha(big) + "  -")
    with open(phone("back"), "rb") as f:
        check("the phone has the same bytes", sha(f.read()) == sha(big))
    good("move within the phone", "mkdir -p to && mv back to/ && [ ! -e back ] && [ -e to/back ]")
    good("move to Ubuntu and back", "mv to/back ~/x && [ ! -e to/back ] && mv ~/x to/y && cmp to/y big && rm -r to big")
    good("append, cut, holes", "echo a > t; echo b >> t; echo c >> t; [ \"$(cat t)\" = $'a\\nb\\nc' ] && truncate -s 2 t && [ $(cat t) = a ] && "
         "truncate -s 1000000 t && [ $(stat -c %s t) = 1000000 ] && rm t")
    good("dates survive cp -p", "touch -d '2020-01-02 03:04:05.678901 UTC' d && cp -p d d2 && [ $(stat -c %Y d2) = 1577934245 ] && rm d d2")
    good("chmod and chown are taken and ignored", "touch m && chmod 777 m && chown ubuntu:ubuntu m && stat -c '%a %U' m && rm m", "600 ubuntu")
    code, out = sh("ln -s big l || ln big l2; ls -d l l2 2>/dev/null; true")
    check("links are refused, not faked", code == 0 and "l" not in out.splitlines() and "supported" in out, out)
    good("a program is not run from there", "printf '#!/bin/sh\\n' > p.sh; ! ./p.sh 2>/dev/null; rm p.sh")
    code, out = sh("cat big 2>&1; ls -la /mnt/phone 2>&1", user="nobody", cwd="/")
    check("another account sees nothing", "Permission denied" in out, out)

    # 밖으로
    os.symlink("/etc/passwd", phone("out"))
    os.symlink("/etc", phone("outdir"))
    code, out = sh("cat out outdir/passwd /mnt/phone/../../etc/hostname; echo x > out; ls outdir/")
    check("no way out through a link", "root:" not in out, out)
    os.remove(phone("out"))
    os.remove(phone("outdir"))
    for d in ("data", "obb", "media"):
        put(f"Android/{d}/f", b"x")
    good("Android shows only media", "ls Android", "media")
    code, out = sh("cat Android/data/f; rm -rf Android/data; mkdir Android/new; mv Android A; rm -rf Android/obb; true")
    check("other apps' data is out of reach", out.count("Permission denied") >= 3 and os.path.exists(phone("Android/data/f")) and os.path.exists(phone("Android/obb/f")), out)

    # 폰에서 바뀐 것
    put("live", b"one")
    good("read once", "cat live", "one")
    put("live", b"two")
    good("a change on the phone with the same size shows at once", "cat live", "two")
    put("live", b"three!")
    good("and a longer one", "cat live", "three!")
    os.remove(phone("live"))
    good("and a removal", "! [ -e live ]")
    good("a shared writable map is refused at once", """python3 - <<'P'
import mmap, os
f = open('map', 'w+b'); f.write(b'x' * 8192); f.flush()
m = mmap.mmap(f.fileno(), 8192, mmap.MAP_PRIVATE); assert m[0] == 120
r = open('map', 'rb'); m = mmap.mmap(r.fileno(), 8192, prot=mmap.PROT_READ); assert m[1] == 120
try: mmap.mmap(f.fileno(), 8192)
except OSError as e: print(e.errno)
os.remove('map')
P""", "22")
    code, out = sh("df -B1 --output=size,avail . | tail -1; stat -f -c %T .")
    s = os.statvfs(SHARED)
    check("free space is the phone's", abs(int(out.split()[0]) - s.f_blocks * s.f_frsize) < 1 << 20, out)


def programs(m):
    good("git", "rm -rf g h; git init -q g && cd g && git config user.name a && git config user.email a@example.com && seq 1000 > f && git add f && "
         "git commit -qm 하나 && seq 2000 > f && git commit -qam 둘 && git gc -q && git clone -q . ../h && cd ../h && git log --oneline | wc -l && git fsck", None)
    good("rsync twice, nothing left to do", "mkdir -p ~/r/한글 && seq 9 > ~/r/한글/a && head -c 3000000 /dev/urandom > ~/r/b && rsync -rt ~/r/ r/ && "
         "rsync -rtin ~/r/ r/ && diff -r ~/r r", "")
    good("tar and zip", "tar cf t.tar r && mkdir t && tar xf t.tar -C t && diff -r r t/r && zip -qr z.zip r && mkdir z && unzip -q z.zip -d z && diff -r r z/r")
    good("sqlite", "sqlite3 a.db 'create table t(x); insert into t values(1),(2);' && sqlite3 a.db 'select sum(x) from t; pragma integrity_check'", "3\nok")
    code, out = sh("sqlite3 w.db 'pragma journal_mode=wal; create table t(x);'; ls w.db*")
    print("     sqlite WAL:", code, out.replace("\n", " | "))
    good("vim", "echo old > v.txt && vim.tiny -u NONE -es -c 's/old/new/' -c wq v.txt; cat v.txt", "new")
    good("removing all of it", "rm -rf g h r t z t.tar z.zip a.db w.db* v.txt && ls -A | grep -v -e 이름 -e Android | wc -l", "0")


def save(m):
    good("start", "printf '%0100000d' 0 > doc")
    seen, stop = set(), []

    def look():
        while not stop:
            with open(phone("doc"), "rb") as f:
                b = f.read()
            seen.add((len(b), len(set(b))))

    t = threading.Thread(target=look)
    t.start()
    good("write a temporary file and rename it, 200 times", """python3 - <<'P'
import os
for i in range(200):
    with open('doc.tmp', 'w') as f:
        f.write(str(i % 10) * 100000); f.flush(); os.fsync(f.fileno())
    os.replace('doc.tmp', 'doc')
P""")
    stop.append(1)
    t.join()
    check("the phone always sees a whole document", seen == {(100000, 1)}, seen)
    # 서버가 아무 때나 죽어도
    broken = 0
    for i in range(6):
        put("doc", b"0" * 100000)
        j = Job("i=0; while :; do i=$(((i+1)%10)); head -c 100000 /dev/zero | tr '\\0' $i > doc.tmp && mv doc.tmp doc || exit 1; done", cwd="/mnt/phone")
        time.sleep(1 + i * 0.37)
        m.server.kill()
        j.end(120)
        with open(phone("doc"), "rb") as f:
            b = f.read()
        broken += len(b) != 100000 or len(set(b)) != 1
        m.server = m.mount()
    check("killed in the middle six times, the document is whole", not broken, broken)


def kept(when, why):
    """볼 수 없는 폰을 비었다고 보이면 여기서 백업이 지워진다. 한 칸 위에서 백업할 때도 본다"""
    for user in ("ubuntu", "root"):
        code, out = sh("""back() { rm -rf ~/bk; mkdir -p ~/bk/$2; echo x > ~/bk/$2/IMG_1.jpg; rsync -a --delete $1 ~/bk/; echo "exit $?"; cat ~/bk/$2/IMG_1.jpg && echo "$1 kept"; }
back /mnt/phone/ .; back /mnt/ phone; ls /mnt/phone; echo "ls $?" """, user, "/")
        check(f"{when}: rsync --delete as {user} deletes nothing", out.count("exit 23") == 2 and "/mnt/phone/ kept" in out and "/mnt/ kept" in out, out[-1500:])
        check(f"{when}: ls says why", re.search(rf"ls: .*/mnt/phone.*({why}).*\nls [12]$", out), out[-200:])


def backup(m):
    """m 에는 아직 폰이 붙지 않았다"""
    good("the test can see a deletion", "mkdir -p ~/none ~/bk; echo x > ~/bk/a; rsync -a --delete ~/none/ ~/bk/; ls ~/bk", "", cwd="/")
    kept("before the phone is there", "Permission denied|Input/output error")
    m.server = m.mount()
    good("the phone goes on top", "ls -d /mnt/phone && touch here && rm here", "/mnt/phone")
    os.remove(ON)
    time.sleep(0.5)
    kept("switched off", "Permission denied")
    open(ON, "w").close()
    time.sleep(0.5)
    m.server.kill()
    kept("the server is dead", "Permission denied|Input/output error")
    # 앱이 기다리다 그만두고 다시 부르면 앞의 것이 아직 붙이는 중이다. 앞의 서버를 재워 그때를 만든다
    slow = Server()
    slow.p.send_signal(signal.SIGSTOP)
    m.c.say(id=2, do="mount", options=OPTIONS)
    time.sleep(2)
    m.server = Server()
    m.c.say(id=3, do="mount", options=OPTIONS)
    time.sleep(3)
    slow.p.send_signal(signal.SIGCONT)
    answers = []
    while len(answers) < 2:
        r = m.c.line()
        if r.get("id") in (2, 3):  # 사건이 섞여 온다
            answers.append(r)
    check("two mounts at once both end well", [(a["id"], a["ok"]) for a in answers] == [(2, True), (3, True)], answers)
    good("and it comes back", "touch here && rm here", "")
    good("one layer over the closed folder", "grep -c ' /mnt/phone ' /proc/self/mountinfo", "2", cwd="/")
    slow.p.wait(30)
    m.ask(do="unmount")
    m.server.p.wait(30)
    kept("let go", "Permission denied|Input/output error")
    good("only the closed folder is left", "grep -c ' /mnt/phone ' /proc/self/mountinfo", "1", cwd="/")


def switch(m):
    put("s", b"seen")
    os.remove(ON)
    time.sleep(0.5)
    code, out = sh("ls")
    check("off: the folder does not open", code != 0 and "Permission denied" in out, out)
    code, out = sh("echo x > new; cp /etc/hostname .")
    check("off: saving fails", code != 0 and "Permission denied" in out, out)
    open(ON, "w").close()
    time.sleep(0.5)
    good("on: back without mounting again", "cat s", "seen")
    os.remove(phone("s"))


def full(m):
    subprocess.run(["mount-lazy", SMALL, LAZY], check=True)
    for kind, folder in (("plain", SMALL), ("lazy", LAZY)):
        s = m.mount(Server(folder), path="/mnt/small")
        code, out = sh("""cd /mnt/small; head -c 40000000 /dev/urandom > ~/40; cp ~/40 ~/keep
cp ~/40 x; echo "cp $?"; rm -f x
dd if=~/40 of=y bs=1M; echo "dd $?"; rm -f y
mv ~/40 z; echo "mv $?"; cmp ~/40 ~/keep && echo "the original stays"; rm -f z
head -c 18000000 ~/keep > most; mkdir many ~/few; for i in $(seq 200); do head -c 20000 /dev/urandom > ~/few/$i; done
cp ~/few/* many; echo "cp many $?"; rm many/*
for i in $(seq 200); do cp ~/few/$i many/ 2> /dev/null && echo $i; done > ~/copied; for i in $(cat ~/copied); do cmp ~/few/$i many/$i; done; echo "compared $(wc -l < ~/copied)"; rm -r many most
head -c 5000000 ~/keep > ~/5; cp ~/5 fits; echo "fits $?"; mv ~/5 moved; echo "moved $?"; rm -r ~/keep ~/few""", cwd="/")
        check(f"{kind} storage: a copy that does not fit fails, and says why", all(f"{w} 1\n" in out for w in ("cp", "dd", "mv", "cp many")) and out.count("No space left on device") >= 4, out[-1500:])
        check(f"{kind} storage: mv keeps the original", "the original stays" in out)
        done = int(re.search(r"compared (\d+)", out)[1])
        check(f"{kind} storage: every small file that cp called copied is whole", 100 < done < 200 and "differ:" not in out and "EOF on" not in out, f"{done} of 200")
        check(f"{kind} storage: and what fits is there", "fits 0\nmoved 0" in out and code == 0
              and sha(open(f"{SMALL}/fits", "rb").read()) == sha(open(f"{SMALL}/moved", "rb").read()) and os.path.getsize(f"{SMALL}/fits") == 5000000)
        os.remove(f"{SMALL}/fits")
        os.remove(f"{SMALL}/moved")
        m.ask(do="unmount", path="/mnt/small")
        s.p.wait(30)
        check("the server ends when Ubuntu lets go", s.p.returncode == 0)
    subprocess.run(["fusermount3", "-u", LAZY], check=True)


# D 는 디스크를 쓰는 한순간에도 보인다. 처음 볼 때부터 끝까지 그대로 D 인 것만 멎은 것이다. 실마다 보고, 커널의 것도 센다.
# 디스크를 내내 쓰는 것도 볼 때마다 D 일 수 있지만 그런 것은 그동안 수없이 깼다 잔다. 가끔(본 횟수보다 드물게) 깨어 다시 자는 것은 멎은 것으로 센다.
# cmdline 은 읽지 않는다: 멎은 것이 제 메모리를 쥐고 있으면 읽는 쪽도 멎는다
STUCK = r"""python3 - %d %g <<'E'
import glob, re, sys, time

def look():
    found = {}
    for path in glob.glob("/proc/[0-9]*/task/[0-9]*"):
        try:
            name, rest = open(path + "/stat").read().split("(", 1)[1].rsplit(")", 1)
            rest = rest.split()
            if rest[0] == "D":
                woke = int(re.search(r"^voluntary_ctxt_switches:\s*(\d+)", open(path + "/status").read(), re.M)[1])
                found[path, rest[19]] = name, woke   # 번호가 다시 쓰여도 시작한 때가 다르다
        except (OSError, IndexError):   # 그새 끝났다
            pass
    return found

looks, pause = int(sys.argv[1]), float(sys.argv[2])
first = left = look()
for _ in range(looks - 1):
    if not left:
        break
    time.sleep(pause)
    now = look()
    left = {k: now[k] for k in left if k in now}
for (path, start), (name, woke) in left.items():
    woke -= first[path, start][1]
    if woke >= looks:
        continue
    try:
        stack = open(path + "/stack").read()
    except OSError as e:
        stack = str(e)
    print(path.split("/")[-1], name, "woke", woke, "times\n" + stack)
E"""


def stuck(looks=26, pause=0.2):
    """멎은 것의 번호, 이름, 커널 안의 자리. 없으면 빈 글"""
    code, out = sh(STUCK % (looks, pause), "root", "/")
    return out if code == 0 else f"exit {code}: {out}"


def finds_stuck(m):
    """stuck() 이 멎은 것은 잡고 바쁜 것은 잡지 않는가"""
    busy = Job("while :; do dd if=/dev/zero of=/var/tmp/busy bs=4k count=200 oflag=dsync 2> /dev/null; done", "root", "/")
    seen = any("dd" in stuck(looks=1) for _ in range(50))
    out = stuck()
    check("a program that keeps writing to the disk is seen waiting, but does not count as hung", seen and out == "", f"seen {seen}: {out}")
    busy.l.s.close()
    # 살아 있지만 답하지 않는 서버: 읽는 프로그램이 커널 안에서 기다린다
    m.server.p.send_signal(signal.SIGSTOP)
    try:
        j = Job("exec cat /mnt/phone/dir/f", cwd="/")
        time.sleep(2)
        out = stuck()
    finally:
        m.server.p.send_signal(signal.SIGCONT)
    check("a program waiting for a silent server counts as hung, with its place in the kernel", re.search(r"^\d+ cat woke \d+ times\n.*p9_client", out, re.M | re.S), out)
    j.end(60)
    check("and goes on when the server answers", (j.code, j.out) == (0, b"hello"), (j.code, j.out))


def kill(m):
    put("dir/f", b"hello")
    finds_stuck(m)
    put("long", b"\0" * (300 << 20))
    shell = Job("exec bash -i 2>&1", cwd="/mnt/phone/dir")
    shell.type(b"exec 5<f; echo rea''dy\n")
    shell.until(b"ready")
    reader = Job("cat /mnt/phone/long > /dev/null")
    writer = Job("while :; do cp /mnt/phone/long /mnt/phone/long2 || exit 7; done")
    lister = Job("while ls -lR /mnt/phone > /dev/null; do :; done; exit 8")
    time.sleep(3)
    t = time.time()
    m.server.kill()
    codes = [j.end(60).code for j in (reader, writer, lister)]
    check("programs in the middle get an error", all(codes), f"{codes} after {time.time() - t:.1f} s")
    t = time.time()
    code, out = sh("ls /mnt/phone; cat /mnt/phone/long; echo x > /mnt/phone/n; stat -f /mnt/phone; true", cwd="/")
    check("so does whatever comes next, at once", time.time() - t < 20 and code == 0, f"{time.time() - t:.1f} s: {out.splitlines()[:2]}")
    hung = stuck()
    check("nothing hangs", hung == "", hung)
    m.server = m.mount()
    good("mounted again", "cat dir/f", "hello")
    shell.type(b"cat <&5; ls; echo old $?; cd \"$PWD\"; cat f; echo; echo ne''w\n")
    shell.until(b"new")
    text = shell.out.decode()
    check("a shell that stood there gets errors, and cd to the same place brings it back", "old 0" not in text and "hello\r\nnew" in text or "hello\nnew" in text, text[-500:])
    hung = stuck()
    check("still nothing hangs", hung == "", hung)
    shell.type(b"exit\n")
    shell.end(60)
    # 제어만 다시 이어져 새로 붙여도 열려 있던 것은 그대로 쓰인다
    j = Job("exec 5<long; echo ready; read x; tail -c 3 <&5 | wc -c; echo done", cwd="/mnt/phone")
    j.until(b"ready")
    old, m.server = m.server, m.mount()
    j.type(b"\n")
    check("mounting anew does not cut an open file", j.end().out.endswith(b"3\ndone\n"), j.out)
    try:
        old.p.wait(20)
    except subprocess.TimeoutExpired:
        pass
    check("the old server ends when its last file is closed", old.p.returncode is not None, old.p.returncode)
    os.remove(phone("long"))
    if os.path.exists(phone("long2")):
        os.remove(phone("long2"))


def speed(m):
    n = 500
    one = os.urandom(3000)
    for i in range(n):
        put(f"many/IMG_{i:05d}.jpg", one)
    put("big", b"\1" * (64 << 20))
    timed = """t() { sync; echo 3 > /proc/sys/vm/drop_caches; a=$(date +%s%N); "$@" > /dev/null; b=$(date +%s%N); echo $(((b-a)/1000000)); }; t """
    kinds = {8: "statfs", 12: "open", 14: "create", 24: "getattr", 40: "readdir", 110: "walk", 116: "read", 118: "write", 120: "clunk"}

    def run(what, script, msize=None):
        """따로 붙여서 돌린다: 끊은 서버가 받은 요청의 수를 적고 끝난다"""
        s = m.mount(options=re.sub(r"msize=\d+", f"msize={msize}", OPTIONS) if msize else OPTIONS)
        code, ms = sh(timed + script, "root")
        m.ask(do="unmount")
        s.p.wait(60)
        last = [l for l in open(f"{WORK}/server.log").read().splitlines() if l.startswith("served")][-1]
        asked = {int(k): int(v) for k, v in (w.split("x") for w in last.split()[1:])}
        print(f"speed  {what}: {ms} ms, {sum(asked.values())} requests ({', '.join(f'{kinds[k]} {v}' for k, v in asked.items() if k in kinds)})", flush=True)

    m.ask(do="unmount")
    m.server.p.wait(60)
    run("nothing", "true")
    run(f"names of {n}", "ls -f many")
    run(f"ls -l of {n}", "ls -l many")
    run(f"read {n} files of 3 KB", "sh -c 'cat many/*'")
    for msize in (28696, 32768, 131096, 524312):
        run(f"read 64 MB, msize {msize}", "dd if=big of=/dev/null bs=1M status=none", msize)
        run(f"write 64 MB, msize {msize}", "dd if=/dev/zero of=w bs=1M count=64 status=none", msize)
    m.server = m.mount()
    shutil.rmtree(phone("many"))
    os.remove(phone("big"))
    os.remove(phone("w"))


# 파이프에 든 쪽은 커널이 옮기지 못한다. 두 파이프에 번갈아 한 쪽씩 넣고 하나를 닫으면 빈 자리가 한 쪽짜리로 흩어진다.
# 그래도 남은 큰 덩어리(128KB 의 버퍼는 이어진 256KB 를 달라고 한다)는 패킷 소켓의 고리로 집어 간다. 커널은 다른 프로그램의 쪽을 옮겨서도
# 만들어 내므로, 옮기라고 시켜도 더 나오지 않을 때까지 한다
CRUMBS = """
import fcntl, os, resource, socket, struct, time
def left(): return int(next(l for l in open("/proc/meminfo") if l.startswith("MemFree")).split()[1]) >> 10
def pipe():
    r, w = os.pipe()
    fcntl.fcntl(w, 1031, 1 << 20)
    return r, w
resource.setrlimit(resource.RLIMIT_NOFILE, (9000, 9000))
os.sync()
open("/proc/sys/vm/drop_caches", "w").write("3")
keep, drop, page = [], [], b"x" * 4096
while left() > 60:
    a, b = pipe(), pipe()
    keep.append(a); drop.append(b)
    for _ in range(256):
        os.write(a[1], page); os.write(b[1], page)
for r, w in drop:
    os.close(r); os.close(w)
rings, taken, none = [], 0, 0
while True:
    joined = [int(n) for n in open("/proc/buddyinfo").readline().split()[4:]]
    big = [(k, n) for k, n in enumerate(joined) if k > 5 and n]
    if none < 20:
        none = 0 if big else none + 1
        if not big: open("/proc/sys/vm/compact_memory", "w").write("1")
        if none == 20: print("ready", len(keep), "MB kept,", taken, "MB of big blocks taken", flush=True)
    for k, n in big:
        if taken > 250: break
        s = socket.socket(socket.AF_PACKET, socket.SOCK_RAW, 0)
        s.setsockopt(263, 5, struct.pack("IIII", 4096 << k, n, 4096, n << k))
        rings.append(s)
        taken += (n << k) >> 8
    time.sleep(0.02)
"""


def fragment(m):
    data = os.urandom(96 << 20)
    put("big", data)
    want = sha(data)
    # 버린 캐시 위에서 재야 32KB 와 128KB 가 같은 조건이다. 멎으면 124 로 끝난다.
    # 넷째 뒤의 수는 도는 동안 9P 의 버퍼가 흩어진 메모리(vmalloc)에 있는 것을 본 번수. 커널은 그리로 넘어갈 때 아무 말도 하지 않는다
    script = """while :; do grep -c ' p9_' /proc/vmallocinfo; sleep 0.05; done > /tmp/seen & look=$!
echo 3 > /proc/sys/vm/drop_caches; a=$(date +%s%N); h=$(timeout 200 sha256sum < big); r=$?; b=$(date +%s%N)
echo 3 > /proc/sys/vm/drop_caches; timeout 200 dd if=big of=copy bs=1M conv=fsync status=none; w=$?; c=$(date +%s%N)
kill $look; echo "$r $w $(((b-a)/1000000)) $(((c-b)/1000000)) $(grep -cv '^0$' /tmp/seen) ${h%% *}" """

    def both(when):
        scattered = 0
        for msize in (32768, 131096) * 2:
            m.ask(do="unmount")
            m.server.p.wait(60)
            m.server = m.mount(options=re.sub(r"msize=\d+", f"msize={msize}", OPTIONS))
            code, out = sh(script, "root")
            print(f"       {when}, msize {msize}: {out}", flush=True)
            got = (out.splitlines() or [""])[-1].split()
            whole = os.path.exists(phone("copy")) and sha(open(phone("copy"), "rb").read()) == want
            read, wrote = got[:1] == ["0"], got[1:2] == ["0"]
            check(f"{when}, msize {msize}: reads and writes neither fail nor hang", read and wrote and got[-1] == want and whole)
            check(f"{when}, msize {msize}: a failure is never silent", (not read or got[-1] == want) and (not wrote or whole))
            if os.path.exists(phone("copy")):
                os.remove(phone("copy"))
            if msize > 32768:
                scattered += int(got[4])
        return scattered

    check("joined memory is used while there is some", both("memory whole") == 0)
    hog = Job(f"echo -1000 > /proc/self/oom_score_adj; exec python3 -c '{CRUMBS}'", "root", "/")
    hog.until(b"ready")
    print("      ", hog.out.decode().strip())
    print("      ", sh("grep MemFree /proc/meminfo; cat /proc/buddyinfo", "root", "/")[1].replace("\n", "\n       "))
    scattered = both("memory in crumbs")
    print("      ", sh("cat /proc/buddyinfo; grep -E '^compact_(stall|fail|success)' /proc/vmstat; grep 9p /proc/slabinfo", "root", "/")[1].replace("\n", "\n       "))
    failures = sh("dmesg | grep -c 'page allocation failure'", "root", "/")[1]
    # 이것이 없으면 위의 것은 조각난 메모리를 시험한 것이 아니다. 고침이 없는 커널은 넘어가지 못하고 실패를 알린다
    check("the kernel really ran out of joined memory", scattered > 0 or failures != "0", f"scattered buffers seen {scattered} times, {failures} failures reported")
    del hog
    sh("pkill -x python3", "root", "/")
    os.remove(phone("big"))


def poweroff(m):
    """m 은 다른 단계가 쓰던 것: 붙은 채 끈다"""
    j = Job("exec 5>open; while :; do echo x >&5; sleep 0.1; done", cwd="/mnt/phone")
    time.sleep(1)
    with_it = m.off()
    del j
    m.server.p.wait(30)
    m = Machine("dead")
    s = m.mount()
    j = Job("cd /mnt/phone; exec 5>open; while :; do echo x >&5; sleep 0.1; done 2>/dev/null")
    time.sleep(1)
    s.kill()
    dead = m.off()
    m = Machine("none")
    without = m.off()
    check("turning off is not held up", with_it < without + 8 and dead < without + 8,
          f"mounted {with_it:.1f} s, server dead {dead:.1f} s, never mounted {without:.1f} s")


def main():
    stages = [initrd, backup, files, programs, save, switch, full, kill, speed, fragment, poweroff]
    wanted = sys.argv[1:] or [s.__name__ for s in stages]
    open(ON, "w").close()
    if initrd.__name__ in wanted:
        print("---- initrd", flush=True)
        initrd()
    if wanted == ["initrd"]:
        sys.exit(failed > 0)
    m = Machine("first")
    check("Ubuntu says it is Ubuntu", m.hello["ubuntu"] is True)
    print("     kernel", sh("uname -r", cwd="/")[1], "options", OPTIONS)
    try:
        if "backup" in wanted:
            print("---- backup", flush=True)
            backup(m)
        m.server = m.mount()
        for s in stages:
            if s.__name__ in wanted and s not in (initrd, backup):
                print(f"---- {s.__name__}", flush=True)
                s(m)
    finally:
        log = open(f"{WORK}/server.log").read()
        if re.sub(r"served.*\n", "", log):
            print("server said:\n" + log[-3000:])
        with open(m.console, errors="replace") as f:
            said = f.read()
        # 이어진 메모리가 없다는 알림(fragment)은 뒤에 Call trace 를 하나씩 단다. 그만큼만 봐준다
        said = re.sub(r"(page allocation failure.*?)Call trace", r"\1", said, flags=re.S)
        bad = re.findall(r".*(?:BUG:|WARNING:|Call trace|hung task|blocked for more).*\n", said)
        check("the kernel has nothing to complain about", not bad, "".join(bad[:5]))
        if m.p.poll() is None:
            m.p.kill()
    sys.exit(failed > 0)


main()
