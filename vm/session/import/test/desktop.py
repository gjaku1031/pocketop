#!/usr/bin/python3
"""홈을 갈아 끼우고 뜨는 것을 QEMU 의 진짜 우분투에서 본다: systemd 가 다시 띄우는 프로그램, 떠 있는 KDE, ext4, 전원이 끊긴 때. 컨테이너의 ../test.sh 는 이것을 보지 못한다.

usage: desktop.py <다 깔린 디스크가 있는 폴더(system.img, home.img)>      vm/common.sh 의 in_docker 안에서 (../desktop-test.sh)
"""
import json
import os
import re
import subprocess
import sys
import time

VM = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
sys.path.insert(0, f"{VM}/system/test")
import machine  # noqa: E402
import mirror  # noqa: E402

WORK = f"{VM}/build/test-import"
TOOL = "/run/pocketop/bin/pocketop-home"
# 사람의 프로그램 둘: 죽으면 systemd 가 다시 띄우는 것과, 로그인 밖에서 도는 것. 둘 다 홈에 쉬지 않고 쓴다
BUSY = r"""u=1000; systemctl start user@$u.service
cat > /run/busy.sh <<'X'
#!/bin/bash
exec >> /home/ubuntu/$1.log; while :; do date +%s%N; sleep 0.05; done
X
chmod 755 /run/busy.sh
runuser -u ubuntu -- env XDG_RUNTIME_DIR=/run/user/1000 systemd-run --user --unit=again -p Restart=always -p RestartSec=0 -p StartLimitIntervalSec=0 /run/busy.sh again
setsid runuser -u ubuntu -- /run/busy.sh stray > /dev/null 2>&1 < /dev/null &
sleep 5; [ -s /home/ubuntu/again.log ] && [ -s /home/ubuntu/stray.log ]"""
# 새 홈으로 보낼 것: 파일 하나와 열쇠 하나
PIECE = "mkdir -p /run/t/.ssh && echo {0} > /run/t/which && echo k > /run/t/.ssh/id && chmod 600 /run/t/.ssh/id && {1} start {0} 1000 && tar -C /run/t -c . | {1} take {0} && {1} mark {0} 2"
OURS = "pgrep -u ubuntu -a -f 'busy.sh|kwin|plasma'"
results = []


def check(name, ok, detail=""):
    results.append(bool(ok))
    print("ok  " if ok else "FAIL", name, "" if ok else f"\n     {detail}", flush=True)


def answer(out):
    """답은 마지막 줄의 JSON"""
    try:
        return json.loads(out.splitlines()[-1])
    except (ValueError, IndexError):
        return {}


def main():
    done = sys.argv[1]
    os.makedirs(WORK, exist_ok=True)
    upstream = {h: a.split(",") for h, _, a in (x.partition("=") for x in os.environ["UPSTREAM"].split())}
    net = mirror.Mirror("/cache", "192.0.2.2", upstream)  # noqa: F841
    disks = [f"{WORK}/{n}" for n in ("system.img", "home.img")]
    for d in disks:
        subprocess.run(["cp", "--sparse=always", f"{done}/{os.path.basename(d)}", d], check=True)

    def boot(name):
        vm = machine.Machine(WORK, name, disks, screen="1280x800@60")
        check(f"{name}: 켜진다", vm.wait(lambda e: e["event"] == "install" and e.get("state") == "done", 1800), vm.last)
        vm.sh("mkdir -p /run/systemd/system/pocketop-desktop.service.d /run/systemd/system/pocketop-desktop-ready.service.d;"
              "printf '[Service]\\nEnvironment=D3D_ALWAYS_SOFTWARE=1\\n' > /run/systemd/system/pocketop-desktop.service.d/test.conf;"
              "printf '[Service]\\nEnvironment=POCKETOP_DESKTOP_WAIT=900\\n' > /run/systemd/system/pocketop-desktop-ready.service.d/test.conf; systemctl daemon-reload")
        return vm

    def desktop(vm, name):
        vm.events.clear()
        vm.sh("systemctl start --no-block pocketop-desktop.service")
        up = vm.wait(lambda e: e["event"] == "desktop" and e.get("state") == "up", 3000)
        check(f"{name}: 데스크탑이 뜬다", up, up or vm.sh("journalctl -b --no-pager | tail -40")[1])

    vm = boot("import")
    # ---- 막 깐 우분투에서 담을 것 ----
    code, out = vm.sh(f"{TOOL} candidates | tr '\\0' '\\n'")
    ours = [p for p in out.splitlines() if "pocketop" in p and p != "/etc/dpkg/dpkg.cfg.d/pocketop-lang" or p == "/etc/xdg/kwinrc"]
    check("우리가 놓은 그대로인 것은 담을 것이 아니다", code == 0 and "/etc/hosts" in out and not ours, ours or out)
    print("     막 깐 우분투의 홈 밖의 것 (앱이 backup/OldUbuntu 로 더 가린다. ImportReportTest 의 목록):\n" + out, flush=True)
    print(vm.sh("grep -v '^#' /etc/hosts /etc/fstab /etc/environment /etc/modules /etc/apparmor.d/local/*")[1], flush=True)

    # ---- 막 깐 홈 ----
    print(vm.sh("findmnt /home; ls -lA /home /etc/skel; find /home/ubuntu -ls")[1], flush=True)
    code, out = vm.sh(PIECE.format("one", TOOL))
    check("새 홈을 만든다", code == 0, out)
    code, out = vm.sh(f"{TOOL} swap one")
    check("막 깐 그대로인 홈은 남기지 않는다", "kept" in answer(out) and answer(out)["kept"] is None, out)

    # ---- 데스크탑이 떠 있고 프로그램이 홈에 쓰는 가운데 바꾼다 ----
    desktop(vm, "바꾸기 전")
    check("홈에 쓰는 프로그램을 띄운다", vm.sh(BUSY)[0] == 0)
    code, out = vm.sh(PIECE.format("two", TOOL))
    check("도는 동안 새 홈을 만든다", code == 0 and "busy.sh" in vm.sh(OURS)[1], out)
    began = time.time()
    code, out = vm.sh(f"{TOOL} swap two")
    print(f"     바꾸는 데 {time.time() - began:.0f}초", flush=True)
    check("모두 닫고 바꾼다", answer(out).get("kept") == "recovered-home", out)
    code, out = vm.sh(f"{OURS}; cat /home/ubuntu/which; stat -c '%U %a' /home/ubuntu /home/ubuntu/.ssh/id; ls -A /home")
    check("다시 뜬 것이 없고 새 홈이다", re.fullmatch(r"two\nubuntu 7\d\d\nubuntu 600\n(lost\+found\n)?ubuntu", out), out)
    a = vm.sh("cd /home/ubuntu/recovered-home; cat which; wc -c again.log stray.log; ls .config")[1]
    time.sleep(3)
    b = vm.sh("cd /home/ubuntu/recovered-home; cat which; wc -c again.log stray.log; ls .config")[1]
    check("쓰던 홈이 그대로 남고 더 쓰는 것이 없다", a == b and a.startswith("one\n") and "plasma" in a, (a, b))

    # ---- 떠 있는 데스크탑에서 뜬다 ----
    desktop(vm, "바꾼 뒤")
    check("다시 홈에 쓰게 한다", vm.sh(BUSY)[0] == 0)
    began = time.time()
    code, out = vm.sh(f"{TOOL} write < /dev/null > /run/b.tar 2> /run/err; echo $?; cat /run/err; findmnt -no OPTIONS /home | cut -c1-2; {OURS}; "
                      "tar -xOf /run/b.tar linuxfs/home/ubuntu/again.log | cmp - /home/ubuntu/again.log && tar -xOf /run/b.tar linuxfs/home/ubuntu/stray.log | cmp - /home/ubuntu/stray.log && echo same")
    print(f"     뜨는 데 {time.time() - began:.0f}초", flush=True)
    check("모두 닫고 뜬다. 뜬 것과 홈이 같다", out == "0\nrw\nsame", out)
    code, out = vm.sh(f"exec 5>> /home/ubuntu/held; {TOOL} write < /dev/null 2>&1 > /dev/null; echo; findmnt -no OPTIONS /home | cut -c1-2")
    check("root 가 쓰고 있으면 뜨지 않고 홈은 쓸 수 있다", '"busy"' in out and out.endswith("rw"), out)
    desktop(vm, "뜬 뒤")

    # ---- 홈 밖에서 담을 것, 깐 꾸러미 ----
    vm.sh("echo mine > /etc/my.conf; echo '# mine' >> /etc/profile; echo '# mine' >> /etc/xdg/kwinrc; echo x > /usr/local/bin/my-pocketop-helper")
    code, out = vm.sh(f"{TOOL} candidates | tr '\\0' '\\n'")
    check("사람이 두거나 고친 것을 안다", code == 0 and {"/etc/my.conf", "/etc/profile", "/etc/xdg/kwinrc", "/usr/local/bin/my-pocketop-helper"} <= set(out.splitlines()), out)
    # 목록에는 우분투의 뼈대도 있다. 새 우분투에도 있으므로 깔 것에서 빠져야 한다
    code, out = vm.sh(f"{TOOL} packages | cut -d' ' -f1 | {TOOL} absent")
    check("뼈대의 꾸러미는 깔 것이 아니다", (code, out) == (0, ""), out)
    code, out = vm.sh(f"echo '{{\"packages\":[\"git\",\"rsync\"],\"sources\":[]}}' | {TOOL} install", timeout=3000)
    check("우분투의 저장소에서 git 과 rsync 를 깐다", answer(out).get("done") and vm.sh("git --version && rsync --version")[0] == 0, out[-1500:])
    code, out = vm.sh(f"{TOOL} packages")
    check("그것이 깐 꾸러미로 보인다", {"git", "rsync"} <= {line.split()[0] for line in out.splitlines()}, out)

    # ---- 전원이 끊긴다 ----
    code, out = vm.sh(PIECE.format("three", TOOL))
    vm.cut()
    vm = boot("cut-while-moving")
    code, out = vm.sh(f"cat /home/ubuntu/which; {TOOL} start three 1000")
    check("옮기다 끊기면 쓰던 홈 그대로이고 이어서 한다", out.startswith("two\n") and answer(out).get("done") == 2, out)
    code, out = vm.sh(f"{TOOL} swap three")
    vm.cut()
    check("다시 바꾼다. 있던 것은 덮지 않는다", answer(out).get("kept") == "recovered-home", out)
    vm = boot("cut-after-swap")
    code, out = vm.sh("cd /home/ubuntu; cat which .ssh/id recovered-home/which recovered-home/recovered-home/which; ls -A /home")
    check("바꾼 바로 뒤에 끊겨도 새 홈과 쓰던 홈이 다 있다", re.fullmatch(r"three\nk\ntwo\none\n(lost\+found\n)?ubuntu", out), out)

    # ---- 맞바꾼 바로 뒤에 전원이 끊기고, 우분투를 다시 깐다: 시스템 디스크는 새것이고 홈의 디스크는 그대로다 ----
    code, out = vm.sh(PIECE.format("four", TOOL))
    vm.sh(f"sed 's/^        kept = put_away()/        os.kill(os.getpid(), 9)/' {TOOL} > /run/dies; python3 /run/dies swap four")
    code, out = vm.sh("cat /home/ubuntu/which /home/.pocketop-import/new/which")
    vm.cut()
    check("(맞바꾸고 쓰던 홈을 치우기 전이다)", out == "four\nthree", out)
    subprocess.run(["cp", "--sparse=always", f"{done}/system.img", disks[0]], check=True)
    vm = boot("reinstalled")
    code, out = vm.sh("for i in $(seq 120); do [ -e /home/.pocketop-import ] || break; sleep 1; done; cd /home/ubuntu; cat which recovered-home/which recovered-home/recovered-home/which; ls -A /home")
    check("다시 깐 우분투가 켜지며 쓰던 홈을 제자리에 둔다", re.fullmatch(r"four\nthree\ntwo\n(lost\+found\n)?ubuntu", out),
          out + vm.sh("systemctl status --no-pager pocketop-home.service")[1])
    vm.power_off(60)


main()
print(f"{'모두 통과' if all(results) else '어긋난 것 %d' % results.count(False)} ({len(results)})")
sys.exit(not all(results))
