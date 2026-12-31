#!/bin/bash
# 컨테이너 안에서: 앱의 코드를 짓고, 지어낸 저장소를 차리고, relay 를 띄워 ImportRelay 를 돌린다
set -euo pipefail
src=/pocketop/android/app/src p=io/github/gjaku1031/pocketop here=/pocketop/vm/session/import
grep -q '^tmpfs /home tmpfs ' /proc/mounts || { echo "/home 이 tmpfs 가 아니다: 돌리지 않는다"; exit 1; }
stand=/pocketop/vm/session/terminal/test   # 안드로이드의 껍데기와 글의 이름은 터미널의 시험대와 함께 쓴다
python3 $stand/names.py /tmp/gen $src/main/java $src/avf/java
mkdir -p /tmp/classes
javac -encoding UTF-8 -proc:none -nowarn -XDignore.symbol.file -d /tmp/classes -cp /jar/android.jar:/jar/annotation.jar:/jar/json.jar \
  -sourcepath $here/test/host:$stand/host:/tmp/gen:$src/main/java:$src/avf/java:$src/testAvf/java:/pocketop/android/moonlight/src/main/java -implicit:class \
  $here/test/host/$p/backup/ImportRelay.java $stand/host/android/*/*.java 2> /tmp/javac.log || { grep -A3 "error:" /tmp/javac.log; exit 1; }

# 막 깐 홈과, 앱이 깐 꾸러미의 이름
install -d -o ubuntu -g ubuntu -m 750 /home/ubuntu
cp /etc/skel/.[!.]* /home/ubuntu/ && chown ubuntu:ubuntu /home/ubuntu/.[!.]*
mkdir -p /run/pocketop/bin /var/lib/pocketop /var/repo/{ubuntu,theirs,forged}
apt-mark showmanual > /var/lib/pocketop/given-system
cp $here/payload/bin/pocketop-home /run/pocketop/bin/ && chmod a+x /run/pocketop/bin/pocketop-home

# 저장소 셋: 우분투의 것 노릇, 사람이 더한 것, 열쇠가 다른 것
deb() { # <저장소> <이름> [칸…]
    local d; d=$(mktemp -d); mkdir -p "$d/DEBIAN" "$d/usr/share/$2" "$d/etc/$2"; echo x > "$d/usr/share/$2/file"; echo shipped > "$d/etc/$2/conf"
    { printf 'Package: %s\nVersion: 1\nArchitecture: all\nMaintainer: a <a@example.com>\nDescription: x\n' "$2"; printf '%s\n' "${@:3}"; } | sed '/^$/d' > "$d/DEBIAN/control"
    echo "/etc/$2/conf" > "$d/DEBIAN/conffiles"
    dpkg-deb --root-owner-group -b "$d" "/var/repo/$1/$2.deb" > /dev/null; rm -r "$d"
}
export GNUPGHOME=/tmp/gnupg; mkdir -m 700 $GNUPGHOME
for k in ubuntu theirs other; do gpg -q --batch --passphrase '' --quick-gen-key "$k@example.com" ed25519 sign never 2> /dev/null; gpg --armor --export "$k@example.com" > "/var/repo/$k.asc"; done
deb ubuntu git; deb ubuntu rsync; deb ubuntu editor; deb ubuntu clash 'Conflicts: keepme'; deb ubuntu keepme
deb theirs vendorapp; deb forged forgedapp
sign() { (cd "/var/repo/$1" && apt-ftparchive packages . > Packages && apt-ftparchive -o APT::FTPArchive::Release::Suite=s release . > /tmp/Release && mv /tmp/Release Release && gpg -q --batch -u "$2@example.com" --clearsign -o InRelease Release); }
sign ubuntu ubuntu; sign theirs theirs; sign forged other
python3 -m http.server -d /var/repo --bind 127.0.0.1 8000 > /dev/null 2>&1 &
for _ in $(seq 100); do (: < /dev/tcp/127.0.0.1/8000) 2> /dev/null && break; sleep 0.1; done
rm -f /etc/apt/sources.list.d/* /etc/apt/apt.conf.d/docker* /etc/dpkg/dpkg.cfg.d/docker*
install -D -m 644 /var/repo/ubuntu.asc /etc/apt/keyrings/base.asc
printf 'Types: deb\nURIs: http://127.0.0.1:8000/ubuntu\nSuites: ./\nSigned-By: /etc/apt/keyrings/base.asc\n' > /etc/apt/sources.list.d/base.sources
apt-get -q update > /dev/null; apt-get -q install -y keepme > /dev/null 2>&1; echo keepme >> /var/lib/pocketop/given-system

base=21000
cp "$RELAY" /run/pocketop/bin/pocketop-relay && chmod a+x /run/pocketop/bin/pocketop-relay
/run/pocketop/bin/pocketop-relay -tcp 127.0.0.1 -tcp-base $base 2> /tmp/relay.log &
for _ in $(seq 100); do grep -qs protocol /tmp/relay.log && break; sleep 0.1; done
java -cp /tmp/classes:/jar/json.jar:/jar/annotation.jar:/jar/android.jar io.github.gjaku1031.pocketop.backup.ImportRelay $base 2> /tmp/app.log ||
  { echo "---- 앱의 로그"; tail -40 /tmp/app.log; echo "---- relay"; tail -20 /tmp/relay.log; exit 1; }
