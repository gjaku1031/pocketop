"""link-test.sh 의 몸통. 인자: <폰에서 본 rootfs> <폰에서 본 /run/pocketop> [arm]"""
import os
import signal
import socket
import subprocess
import sys
import time

ROOT, RUN, ARM = sys.argv[1], sys.argv[2], "arm" in sys.argv[3:]
lines = [l.rstrip("\n").split(" ", 1) for l in open("/launch.txt") if l.strip() and l[0] != "#"]
COMMAND = [v.replace("@ROOT@", ROOT).replace("@RUN@", RUN) for k, v in lines if k == "exec"]
ENV = dict(v.split("=", 1) for k, v in lines if k == "env")
bad = 0


def check(name, ok, more=""):
    global bad
    print(("ok   " if ok else "FAIL ") + name + ("" if ok or not more else "\n" + more))
    bad += not ok


def start():
    """앱처럼: SIGTERM 이 막힌 채 뜬다 (F-61)"""
    return subprocess.Popen(COMMAND, stdin=subprocess.DEVNULL, stdout=open("/tmp/daemon.log", "a"), stderr=subprocess.STDOUT,
                            preexec_fn=lambda: signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM]))


def connects():
    """드라이버가 여는 그 주소로"""
    for _ in range(30):
        try:
            with socket.socket(socket.AF_UNIX) as s:
                s.connect(ENV["TERMUX_VA_SOCKET"])
                return True
        except OSError:
            time.sleep(0.1)
    return False


def ends(p, seconds):
    try:
        return p.wait(seconds) is not None
    except subprocess.TimeoutExpired:
        return False


def log():
    return open("/tmp/daemon.log").read()


def decode():
    """ffmpeg 가 드라이버로 푼 그림들의 밝기 (장마다 하나, 한 색이 아니면 None)와 stderr"""
    env = dict(os.environ, **ENV, LD_PRELOAD="/gpu.so", DD_DRM_STANDIN="/dev/null")
    env["TERMUX_VA_GPU_BACKEND"] = "sw"
    r = subprocess.run(["ffmpeg", "-nostdin", "-v", "warning", "-init_hw_device", "vaapi=v:/dev/dri/renderD128", "-hwaccel", "vaapi", "-hwaccel_device", "v",
                        "-hwaccel_output_format", "vaapi", "-i", "/tmp/a.mp4", "-vf", "hwdownload,format=nv12", "-f", "rawvideo", "-"],
                       env=env, capture_output=True, timeout=60)
    size, y = W * H * 3 // 2, W * H
    pictures = [r.stdout[i:i + size] for i in range(0, len(r.stdout) - size + 1, size)]
    return [p[0] if p[:y] == p[:1] * y else None for p in pictures], r.stderr.decode(errors="replace")


d = start()
check("드라이버가 여는 주소에서 데몬이 듣는다", connects(), log())
if ARM:
    W, H, N = 320, 192, 30
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", f"testsrc2=s={W}x{H}:r=30:d=1", "-c:v", "libx264", "-pix_fmt", "yuv420p", "/tmp/a.mp4"], check=True)
    got, err = decode()
    check(f"{N}장이 모두 데몬을 지나 풀린다", got == [90] * N, f"  받은 장 {len(got)}: {got[:5]}\n{err[-1500:]}\n{log()[-1500:]}")
d.send_signal(signal.SIGTERM)
check("SIGTERM 은 막혀 있어 듣지 않는다 (앱이 이것으로 끝내면 안 되는 까닭)", not ends(d, 1))
d.kill()
check("SIGKILL 로 바로 끝난다", ends(d, 1))
if ARM:
    got, err = decode()
    check("데몬이 없으면 드라이버가 물러난다 (프로그램이 CPU 로 푼다)", not got and "vaapi" in err.lower(), err[-1500:])
d = start()
check("죽고 남은 소켓 파일이 있어도 다시 뜬다", connects(), log())
d.kill(); d.wait()
if not ARM:
    print("건너뜀: 드라이버로 푸는 것은 arm64 리눅스에서만 (지금 " + os.uname().machine + ")")
sys.exit(1 if bad else 0)
