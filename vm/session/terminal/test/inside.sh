#!/bin/bash
# 컨테이너 안에서: 앱의 코드를 짓고, 게스트의 자리를 켤 때처럼 놓고, relay 를 띄워 Terminal 을 돌린다
set -euo pipefail
src=/pocketop/android/app/src p=io/github/gjaku1031/pocketop here=/pocketop/vm/session/terminal
python3 $here/test/names.py /tmp/gen $src/main/java $src/avf/java $src/test/java
mkdir -p /tmp/classes
javac -encoding UTF-8 -proc:none -nowarn -XDignore.symbol.file -d /tmp/classes -cp /jar/android.jar:/jar/annotation.jar:/jar/json.jar:'/jar/app/*' \
  -sourcepath $here/test/host:/tmp/gen:$src/main/java:$src/avf/java:$src/testAvf/java:$src/test/java:/pocketop/android/moonlight/src/main/java -implicit:class $here/test/host/$p/guest/Terminal.java \
  $here/test/host/android/*/*.java 2> /tmp/javac.log ||
  { grep -A3 "error:" /tmp/javac.log; exit 1; }
mkdir -p /run/pocketop
cp -RL $here/payload/. /pocketop/vm/session/net/payload/. /run/pocketop/ && cp -RL $here/disk/. /
cp "$RELAY" /run/pocketop/bin/pocketop-relay
chmod a+x /run/pocketop/bin/*
base=21000
# 스크립트가 뒤로 띄운 것은 SIGINT 를 무시한 채 시작하고 그 터미널의 Ctrl+C 도 듣지 않게 된다. systemd 가 띄우면 그렇지 않다
env --default-signal=INT,QUIT /run/pocketop/bin/pocketop-relay -tcp 127.0.0.1 -tcp-base $base 2> /tmp/relay.log &
for _ in $(seq 100); do grep -qs protocol /tmp/relay.log && break; sleep 0.1; done
cd /pocketop/android/app
java -cp /tmp/classes:/jar/json.jar:/jar/annotation.jar:/jar/android.jar io.github.gjaku1031.pocketop.guest.Terminal $base 2> /tmp/app.log ||
  { echo "---- 앱의 로그"; tail -40 /tmp/app.log; echo "---- relay"; tail -20 /tmp/relay.log; exit 1; }
