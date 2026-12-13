"""herdr 를 우분투에 받는다: 사람이 그러자고 했을 때, 심사받은 판만, sha256 이 맞을 때만."""
import hashlib
import os
import re
import tempfile
import urllib.request

from paths import HOME
from words import t

VERSION = "0.9.5"
URL = "https://github.com/herdrdev/herdr/releases/download/v%s/herdr-linux-aarch64" % VERSION
SHA256 = "17d7536f2da50859523680ef279dffcac8e4a235f4e46fe8da6c2ec44141897c"
SIZE = 27900752
# herdr 의 설치 기본 자리: 그 뒤로 올리는 것은 사람이 `herdr update` 로 한다
BINARY = os.path.join(HOME, ".local/bin/herdr")
CONFIG = os.path.join(HOME, ".config/herdr/config.toml")


def download(url=URL, digest=SHA256, size=SIZE, to=BINARY):
    """옆 이름에 받아 확인한 뒤 바꿔 넣는다. 맞지 않으면 ValueError 이고 아무것도 남기지 않는다"""
    os.makedirs(os.path.dirname(to), exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(to), prefix=".herdr.")
    try:
        got, seen = hashlib.sha256(), 0
        with os.fdopen(fd, "wb") as out, urllib.request.urlopen(url, timeout=30) as r:
            while seen <= size:
                part = r.read(1 << 16)
                if not part:
                    break
                got.update(part)
                seen += len(part)
                out.write(part)
        if seen != size or got.hexdigest() != digest:
            raise ValueError(t("받은 파일이 심사한 herdr 와 달라요. 넣지 않았어요", "The download is not the reviewed herdr. It was not installed"))
        os.chmod(tmp, 0o755)
        os.replace(tmp, to)
    except BaseException:
        os.unlink(tmp)
        raise


def terminal_toast():
    """우분투 안에서 도는 herdr 의 알림도 폰으로 오게 한다. 사람이 알림을 이미 정했으면 건드리지 않는다"""
    try:
        with open(CONFIG, encoding="utf-8") as f:
            old = f.read()
    except FileNotFoundError:
        old = ""
    if re.search(r"^\s*(\[\s*ui\s*\.\s*toast\s*\]|(ui\s*\.\s*)?toast\s*[.=]|delivery\s*=)", old, re.M):
        return
    os.makedirs(os.path.dirname(CONFIG), exist_ok=True)
    with open(CONFIG, "a", encoding="utf-8") as f:
        f.write(("\n" if old and not old.endswith("\n") else "") + ("\n" if old else "") + '[ui.toast]\ndelivery = "terminal"\n')


def get(yes):
    if os.access(BINARY, os.X_OK):
        return 0
    if not yes(t("herdr %s 을(를) GitHub 에서 받을까요? (%d MB)", "Download herdr %s from GitHub? (%d MB)") % (VERSION, SIZE // 1000000)):
        return 1
    try:
        download()
    except (OSError, ValueError) as e:
        print(t("herdr 를 받지 못했어요: ", "Could not get herdr: ") + str(e))
        return 1
    terminal_toast()
    return 0
