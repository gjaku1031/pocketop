"""tools/ci 의 검사가 함께 쓰는 우분투 쪽 파일 찾기 (검사가 아니다. 불러 쓴다)

우분투에 담기는 것은 guest/ 와, vm/system/build.sh 가 initrd 에 넣는 vm/system·vm/session/* 의 정해진 폴더들이다.
vm/ 의 링크는 guest/ 를 가리키므로 건너뛴다: 같은 파일을 두 번 보지 않는다. 짓는 스크립트, 시험, 문서는 담기지 않는다."""
import glob
import os

# vm/system/build.sh 가 옮겨 담는 폴더와 파일
PARTS = ("payload", "units", "user-units", "disk", "udev", "network", "conf", "packages")
ALONE = ("vm/system/init", "vm/system/dhcp")


def guest_files(root):
    """저장소 root 에서 우분투에 담기는 파일의 상대 경로 (링크와 __pycache__ 는 뺀다)"""
    tops = [os.path.join(root, "guest")]
    for home in [os.path.join(root, "vm/system")] + sorted(glob.glob(os.path.join(root, "vm/session/*"))):
        tops += [os.path.join(home, part) for part in PARTS]
    found = [f for f in ALONE if os.path.isfile(os.path.join(root, f))]
    for top in tops:
        for dp, dn, fn in os.walk(top):
            dn[:] = sorted(d for d in dn if d != "__pycache__")
            paths = [os.path.join(dp, f) for f in sorted(fn)]
            found += [os.path.relpath(p, root) for p in paths if os.path.isfile(p) and not os.path.islink(p)]
    return found
