#!/bin/bash
# tools/ci/ext-publish.sh, ext-pass.sh, ext-key.sh 의 시험 (#37). 쓰는 법: bash tools/ci/ext-publish-test.sh
# 임시 폴더의 저장소와 그 origin, 버릴 키, 가짜 gh 로 돌린다. GitHub 에는 아무것도 쓰지 않는다. minisign 만 처음 한 번 받는다.
set -euo pipefail
cd "$(dirname "$0")/../.."
src=$PWD
tmp=$(mktemp -d)
done=
# 감싸지 않은 명령이 실패하면 set -e 가 말없이 끝낸다. 그때도 어디까지 왔는지와 까닭이 남게
trap '[ -n "$done" ] || { echo "실패: 도중에 멈춤 (마지막 ok 의 다음)"; log; }; rm -rf "$tmp"' EXIT
minisign=$(tools/ci/minisign.sh)
export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_NOSYSTEM=1
export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@example.com GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@example.com
unset GIT_DIR GIT_INDEX_FILE GIT_WORK_TREE POCKETOP_INDEX_KEY POCKETOP_INDEX_KEY_PASSWORD GH_TOKEN RESIGN

INDEX=extensions/index.json
KEYS=android/app/src/main/java/io/github/gjaku1031/pocketop/catalog/IndexKeys.java
HOME_URL=$(sed -n 's/^HOME = "\(.*\)".*/\1/p' tools/ci/ext-index.py)
bad=0
ok() { echo "ok: $1"; }
# 실패하면 도구의 마지막 출력도 남긴다: CI 에서 한 번만 떨어지면 다시 볼 길이 없다 (키는 모두 버릴 것이다)
log() { [ ! -s "$tmp/log" ] || sed 's/^/  | /' "$tmp/log"; }
fail() { echo "실패: $1"; bad=1; log; }
check() { local what=$1; shift; if "$@"; then ok "$what"; else fail "$what"; fi; }

# ---------- 저장소: 목록 도구와, 이 저장소에 있는 확장 하나 ----------
repo=$tmp/repo
git init -q --bare "$tmp/origin.git"
git init -q -b main "$repo"
mkdir -p "$repo/$(dirname "$KEYS")" "$repo/tools/ci" "$repo/extensions"
cp tools/ci/{ext-index.py,ext-manifest-check.py,ext-publish.sh,ext-pass.sh,ext-key.sh,minisign.sh,osi-licenses.txt} "$repo/tools/ci/"
cp -r extensions/schema "$repo/extensions/"
cd "$repo"
git remote add origin "$tmp/origin.git"

# 비밀번호 없는 키 (-W): 비밀번호를 풀 때마다 2초와 메모리 1 GB 가 든다. 비밀번호가 걸린 키는 끝의 "키 준비" 에서 본다
key() { "$minisign" -G -E -W -p "$tmp/$1.pub" -s "$tmp/$1.key" > /dev/null; }
key ours
key other
app_knows() { # 앱에 박힌 공개키를 이것들로
  local k
  { echo 'static final List<String> OFFICIAL = List.of('; for k in "$@"; do echo "  \"$(sed -n 2p "$tmp/$k.pub")\","; done; echo ');'; } > "$KEYS"
}
app_knows ours

save() { git add -A && git commit -qm "$1" && git push -q origin main && git fetch -q origin; }
extension() { # <판>: 확장을 고쳐 main 에 넣고, 그 커밋을 목록에 고정한다
  mkdir -p extensions/ssh
  printf '{"apiVersion":1,"id":"ssh","name":{"en":"Sample"},"summary":{"en":"A sample"},"author":{"name":"Example"},"version":"%s","license":"MIT","minAppVersion":"1.0.0","platforms":["arm64-v8a"],"needs":{"ubuntu":"none"},"permissions":{}}\n' "$1" > extensions/ssh/extension.json
  save "확장 $1"
  printf '{"format":1,"extensions":[{"id":"ssh","repository":"%s","path":"extensions/ssh","version":"%s","commit":"%s","sha256":"%s"}],"removed":[]}\n' \
    "$HOME_URL" "$1" "$(git rev-parse HEAD)" "$(python3 tools/ci/ext-manifest-check.py --digest extensions/ssh)" > "$INDEX"
  save "목록 $1"
}
extension 1.0.0

read_side() { tools/ci/ext-publish.sh read index "$tmp/fetched.json" > "$tmp/log" 2>&1; }
pass() { # <파일>: 워크플로처럼 output 의 한 줄과 환경 변수로 넘겨 제자리에 푼다
  tools/ci/ext-pass.sh pack "$1" > "$tmp/output" 2> "$tmp/log" || return 1
  rm "$1"
  EXT_LIST=$(sed -n 's/^list=//p' "$tmp/output") tools/ci/ext-pass.sh unpack "$1" 2> "$tmp/log"
}
publish() { # [키] [비밀번호] → 출력은 $tmp/log. 읽는 쪽과 올리는 쪽을 차례로
  read_side || return 1
  pass "$tmp/fetched.json" || return 1
  write_side "$@"
}
write_side() {
  if [ -n "${1:-}" ]; then
    # Actions 는 secret 을 끝의 줄바꿈까지 그대로 준다
    local secret password
    secret=$(cat "$tmp/$1.key"; echo .)
    password=${2:-.}
    POCKETOP_INDEX_KEY=${secret%.} POCKETOP_INDEX_KEY_PASSWORD=${password%.} tools/ci/ext-publish.sh write index "$tmp/fetched.json" > "$tmp/log" 2>&1
  else
    tools/ci/ext-publish.sh write index "$tmp/fetched.json" > "$tmp/log" 2>&1
  fi
}
tip() { git ls-remote "$tmp/origin.git" refs/heads/ext-index | cut -f1; }
published() { git -C "$tmp/origin.git" show "ext-index:$1" 2> /dev/null; }
comment() { # 올라간 서명을 <키> 로 확인하고 그 글을 낸다
  published "$INDEX" > "$tmp/got"; published "$INDEX.minisig" > "$tmp/got.sig"
  "$minisign" -V -Q -P "$(sed -n 2p "$tmp/$1.pub")" -m "$tmp/got" -x "$tmp/got.sig" 2> /dev/null
}
stamp() { comment "$1" | sed 's/^timestamp:\([0-9]*\).*/\1/'; }
# shellcheck disable=SC2317,SC2329
said() { grep -qF -- "$1" "$tmp/log"; }

# ---------- 읽는 job 에서 올리는 job 으로 넘기기 ----------
unpack() { EXT_LIST=$1 tools/ci/ext-pass.sh unpack "$tmp/unpacked" 2> "$tmp/log"; }
# shellcheck disable=SC2016  # 셸이 펼칠 만한 글을 그대로 넘긴다
printf '{"글":"$(id) `id` ${{ x }}\\n"}\n\n' > "$tmp/sent"
cp "$tmp/sent" "$tmp/sent.copy"
check "넘긴 글이 바이트까지 같다" pass "$tmp/sent"
check "같다" cmp -s "$tmp/sent" "$tmp/sent.copy"
check "output 은 안전한 글자로 된 한 줄이다" test "$(grep -cE '^list=[A-Za-z0-9+/=]+$' "$tmp/output") $(wc -l < "$tmp/output")" = "1 1"
head -c 97000 /dev/urandom > "$tmp/sent"
check "상한에 가까운 것도 환경 변수 하나로 넘어간다" pass "$tmp/sent"
head -c 98000 /dev/urandom > "$tmp/sent"
if pass "$tmp/sent"; then fail "상한을 넘으면 실패"; else check "상한을 넘으면 실패하고 까닭을 적는다" said "목록이 커서 넘기지 못함"; fi
check "그때는 output 을 내지 않는다" test ! -s "$tmp/output"
: > "$tmp/sent"
if pass "$tmp/sent"; then fail "빈 파일은 넘기지 않는다"; else check "빈 파일은 넘기지 않는다" said "비었음"; fi
if unpack ""; then fail "받은 것이 없으면 실패"; else check "받은 것이 없으면 실패" said "받은 목록이 없음"; fi
# shellcheck disable=SC2016  # 펼치지 않은 글을 준다
if unpack '$(id)'; then fail "base64 가 아니면 실패"; else check "base64 가 아니면 실패" said "base64 가 아님"; fi
if unpack "$(gzip -c "$tmp/sent.copy" | head -c 30 | base64 -w 0)"; then fail "잘린 것은 실패"; else check "잘린 것은 실패" said "풀지 못함"; fi
if unpack "$(head -c $((65 << 20)) /dev/zero | gzip -9c | base64 -w 0)"; then fail "풀면 너무 큰 것은 실패"; else check "풀면 너무 큰 것은 실패" said "풀지 못함"; fi
check "실패하면 파일을 내지 않는다" test ! -e "$tmp/unpacked"
# run 의 글에 식을 끼우면 넘어온 글이 셸의 명령이 된다
check "워크플로의 run 에 식을 끼우지 않는다" test -z "$(grep -E '^ *(- )?run:.*\$\{\{' "$src/.github/workflows/ext-index.yml")"
check "워크플로가 아티팩트를 쓰지 않는다" test -z "$(grep -E 'uses: .*artifact' "$src/.github/workflows/ext-index.yml")"

# ---------- 공식 목록 ----------
check "키가 없으면 만들어 보기만 하고 초록" publish
check "키가 없으면 올리지 않는다" test -z "$(tip)"
check "키가 없다고 적는다" said "서명 키 없음"

check "키가 있으면 올린다" publish ours
check "앱이 읽는 꼴의 글로 서명한다 (Catalog.COMMENT)" grep -qP '^timestamp:[0-9]{1,15}\tfile:index\.json$' <(comment ours)
check "manifest 를 끼운 목록이 올라간다" test "$(published "$INDEX" | jq -r '.extensions[0] | "\(.id) \(.manifest.version) \(.path)"')" = "ssh 1.0.0 extensions/ssh"
check "옛 방식이 아닌 서명이다 (Minisign 은 ED 만 받는다)" test "$(published "$INDEX.minisig" | sed -n 2p | base64 -d | head -c 2)" = ED
check "작업 폴더를 건드리지 않는다" test -z "$(git status --porcelain)"

first=$(tip)
publish ours
check "내용이 그대로면 올리지 않는다" test "$(tip)" = "$first"
before=$(stamp ours)
RESIGN=1 publish ours
check "RESIGN 이면 다시 서명하고, 때는 늘 앞으로 간다" test "$(stamp ours)" -gt "$before"
# 비밀번호 없는 키면 minisign 은 비밀번호를 읽지 않고 끝난다. 쓰는 쪽이 늦어 파이프가 끊겨도 서명은 된 것이다.
# 파이프(64 KB)에 다 들어가지 않는 글을 주면 늘 끊긴다
if RESIGN=1 publish ours "$(printf 'x%.0s' {1..100000})."; then ok "비밀번호를 읽지 않는 키로도 올린다"; else fail "비밀번호를 읽지 않는 키로도 올린다"; fi

# 앞날의 때로 서명된 목록이 올라가 있어도 (시계가 앞서던 runner) 그보다 뒤로 서명한다
put() { # <제목>: $tmp/put 의 파일들을 브랜치에 얹는다
  git clone -q -b ext-index "$tmp/origin.git" "$tmp/clone.$$"
  cp -r "$tmp/put/." "$tmp/clone.$$/"
  git -C "$tmp/clone.$$" add -A && git -C "$tmp/clone.$$" commit -qm "$1" && git -C "$tmp/clone.$$" push -q
  rm -rf "$tmp/clone.$$" "$tmp/put"
}
sign() { # <키> <때>: 올라간 목록을 다시 서명해 $tmp/put 에
  mkdir -p "$tmp/put/extensions"
  [ -f "$tmp/put/$INDEX" ] || published "$INDEX" > "$tmp/put/$INDEX"
  "$minisign" -S -s "$tmp/$1.key" -m "$tmp/put/$INDEX" -x "$tmp/put/$INDEX.minisig" -t "timestamp:$2"$'\t''file:index.json' > /dev/null
}
sign ours 99999999999
put "앞날"
extension 1.1.0
publish ours
check "앞날의 때보다도 뒤로" test "$(stamp ours)" = 100000000000
check "판이 오른 목록" test "$(published "$INDEX" | jq -r '.extensions[0].version')" = 1.1.0

# 서명이 맞지 않는 목록이 올라가 있으면 그 manifest 를 믿지 않고 새로 만든다
mkdir -p "$tmp/put/extensions"
published "$INDEX" | jq -c '.extensions[0].manifest.name.en = "Evil"' > "$tmp/put/$INDEX"
sign other 1
put "남의 키"
publish ours
check "남의 키로 서명된 목록의 manifest 는 쓰지 않는다" test "$(published "$INDEX" | jq -r '.extensions[0].manifest.name.en')" = Sample

now=$(tip)
extension 1.2.0
if publish other; then fail "앱이 모르는 키면 실패"; else check "앱이 모르는 키면 실패하고 까닭을 적는다" said "앱이 이 키를 모른다"; fi
check "올리지 않았다" test "$(tip)" = "$now"

# 키 바꾸기 (ADR-0042): 앱이 둘 다 알 때 새 키로
app_knows ours other
save "새 키를 더함"
before=$(stamp ours)
publish other
check "키를 바꾸면 새 키로 서명된다" test -n "$(stamp other)"
check "때는 옛 키의 서명보다 뒤다" test "$(stamp other)" -gt "$before"

# 목록이 틀렸으면 올리지 않는다
now=$(tip)
sed -i 's/"sha256":"[0-9a-f]*"/"sha256":"'"$(printf 'e%.0s' {1..64})"'"/' "$INDEX"
save "틀린 해시"
if publish other; then fail "묶음 해시가 틀린 목록이면 실패"; else check "묶음 해시가 틀린 목록이면 실패하고 까닭을 적는다" said "묶음의 해시"; fi
check "올리지 않았다" test "$(tip)" = "$now"
git revert --no-edit HEAD > /dev/null
git push -q origin main

# 읽는 쪽과 올리는 쪽은 서로 다른 권한으로 돈다 (PR #117 리뷰)
if POCKETOP_INDEX_KEY=x read_side; then fail "읽는 쪽에 서명 키를 주면 거절"; else check "읽는 쪽에 서명 키를 주면 거절" said "서명 키를 주지 않는다"; fi
extension 1.3.0
git remote set-url --push origin "$tmp/no-such.git"
check "읽는 쪽은 쓰기 권한 없이 된다" read_side
git remote set-url --delete --push origin '.*'
check "읽는 쪽은 아무것도 올리지 않는다" test "$(tip)" = "$now"
cp "$tmp/fetched.json" "$tmp/honest.json"
sed 's/Sample/Evil/' "$tmp/honest.json" > "$tmp/fetched.json"
if write_side other; then fail "읽는 쪽이 바꿔 넘긴 manifest 는 거절"; else check "읽는 쪽이 바꿔 넘긴 manifest 는 거절" said "파일 목록과 다름"; fi
check "올리지 않았다" test "$(tip)" = "$now"
cp "$tmp/honest.json" "$tmp/fetched.json"
check "바꾸지 않은 것은 올린다" write_side other

# ---------- 두 목록이 한 브랜치에 ----------
# 검색은 망을 쓰므로 색인하는 명령만 바꿔치기한다 (색인의 내용과 다시 보기는 ext-index-test.py 가 본다)
mkdir "$tmp/bin"
cat > "$tmp/bin/python3" <<SH
#!/bin/bash
if [ "\$2" = community ]; then cp "$tmp/community.json" "\$4"; [ "\${5:-}" != --previous ] || cp "\$6" "$tmp/previous.json"; else exec "$(command -v python3)" "\$@"; fi
SH
chmod +x "$tmp/bin/python3"
community() {
  PATH=$tmp/bin:$PATH tools/ci/ext-publish.sh read community "$tmp/made.json" > "$tmp/log" 2>&1 || return 1
  pass "$tmp/made.json" || return 1
  tools/ci/ext-publish.sh write community "$tmp/made.json" > "$tmp/log" 2>&1
}
community_list() { # <판>: 커뮤니티 목록 하나
  printf '{"format":1,"extensions":[{"id":"alice.note","repository":"https://github.com/alice/note","version":"%s","commit":"%s","sha256":"%s","tag":"v%s","manifest":%s}]}\n' \
    "$1" "$(printf 'a%.0s' {1..40})" "$(printf 'b%.0s' {1..64})" "$1" "$(jq -c --arg v "$1" '.id = "alice.note" | .version = $v' extensions/ssh/extension.json)" > "$tmp/community.json"
}
community_list 1.0.0
check "커뮤니티 목록을 올린다 (서명 키 없이)" community
check "올라갔다" cmp -s "$tmp/community.json" <(published extensions/community.json)
check "공식 목록과 서명은 그대로다" test -n "$(comment other)"
now=$(tip)
community
check "그대로면 올리지 않고, 만들 때 지난번 것을 준다" test "$(tip)" = "$now" -a -f "$tmp/previous.json"
echo '{"format":1,"extensions":[1]}' > "$tmp/community.json"
if community; then fail "틀린 항목이 든 커뮤니티 목록은 거절"; else check "틀린 항목이 든 커뮤니티 목록은 거절" said "항목의 꼴이 다름"; fi
check "올리지 않았다" test "$(tip)" = "$now"

# 올리는 사이에 다른 쪽이 먼저 올린 경우: 첫 push 를 거절하고 그때 브랜치를 나아가게 한다
cat > "$tmp/origin.git/hooks/update" <<SH
#!/bin/bash
[ -e "$tmp/raced" ] && exit 0
touch "$tmp/raced"
unset GIT_QUARANTINE_PATH
git update-ref refs/heads/ext-index "\$(git commit-tree -p "\$2" -m "먼저 올린 쪽" "\$2^{tree}")"
exit 1
SH
chmod +x "$tmp/origin.git/hooks/update"
community_list 1.1.0
check "밀려도 새 끝에서 다시 올린다" community
check "먼저 올린 쪽의 커밋 위에" test "$(git -C "$tmp/origin.git" log --format=%s -2 ext-index | tail -1)" = "먼저 올린 쪽"
check "올라간 것은 우리 것" cmp -s "$tmp/community.json" <(published extensions/community.json)
check "공식 목록은 여전히 있다" test -n "$(comment other)"
rm "$tmp/origin.git/hooks/update"

# 한 번도 올리지 않은 저장소에서는 커뮤니티가 먼저 브랜치를 만들 수 있다 (서명 키가 없는 동안)
git push -q origin :refs/heads/ext-index
check "브랜치가 없으면 만든다" community
check "다른 파일은 들어가지 않는다" test "$(git -C "$tmp/origin.git" ls-tree -r --name-only ext-index)" = extensions/community.json
check "그 위에 공식 목록" publish other
check "둘 다 있다" test -n "$(comment other)" -a -n "$(published extensions/community.json)"

# ---------- 키 준비 ----------
cat > "$tmp/bin/gh" <<SH
#!/bin/bash
echo "gh \$*" >> "$tmp/gh.log"
case "\$1 \$2" in
  "secret list") cat "$tmp/secrets" ;;
  "secret set") cat > "$tmp/secret.\$3" ;;
  *) exit 1 ;;
esac
SH
chmod +x "$tmp/bin/gh"
: > "$tmp/secrets"
backup=$tmp/backup
make_key() { PATH=$tmp/bin:$PATH tools/ci/ext-key.sh "$backup" > "$tmp/log" 2>&1; }
refused() { if make_key; then fail "$1"; else check "$1" said "$2"; fi; }
refused "백업 폴더가 없으면 거절" "백업 폴더가 없음"
mkdir -m 755 "$backup"
refused "남이 볼 수 있는 폴더면 거절" "700"
chmod 700 "$backup"
echo POCKETOP_INDEX_KEY_PASSWORD > "$tmp/secrets"
refused "secret 이 이미 있으면 거절" "secret 이 이미 있음"
check "거절했으면 아무것도 만들지 않는다" test -z "$(ls "$backup")" -a ! -e "$tmp/secret.POCKETOP_INDEX_KEY"
echo POCKETOP_RELEASE_KEY_ALIAS > "$tmp/secrets"
check "키를 만든다" make_key
check "백업은 나만 읽는다" test "$(stat -c %a "$backup"/* | sort -u)" = 600
check "secret 은 백업과 같다" cmp -s "$backup/pocketop-index.key" "$tmp/secret.POCKETOP_INDEX_KEY"
check "비밀번호 secret 도 같고, 먼저 넣는다" test "$(grep -c . "$tmp/secret.POCKETOP_INDEX_KEY_PASSWORD") $(grep -o 'set .*' "$tmp/gh.log" | head -1)" = "1 set POCKETOP_INDEX_KEY_PASSWORD"
check "화면에는 공개키만" said "$(sed -n 2p "$backup/pocketop-index.pub")"
check "비밀값은 화면에도 gh 의 인자에도 없다" test -z "$(cat "$tmp/log" "$tmp/gh.log" | grep -F -f "$backup/pocketop-index.password" -f <(sed -n 2p "$backup/pocketop-index.key"))"
refused "다시 돌리면 덮지 않는다" "이미 있음: pocketop-index.key"
# 그 secret 둘로 올리기가 된다
cp "$tmp/secret.POCKETOP_INDEX_KEY" "$tmp/made.key"
cp "$backup/pocketop-index.pub" "$tmp/made.pub"
app_knows made
save "만든 키"
now=$(tip)
if publish made wrong; then fail "비밀번호가 틀리면 실패"; else check "비밀번호가 틀리면 실패" said "서명하지 못함"; fi
check "올리지 않았다" test "$(tip)" = "$now"
check "만든 키로 올린다" publish made "$(cat "$tmp/secret.POCKETOP_INDEX_KEY_PASSWORD"; echo .)"
check "만든 키로 서명한 목록이 확인된다" test -n "$(comment made)"
check "비밀값이 로그에 없다" test -z "$(grep -F -f "$backup/pocketop-index.password" -f <(sed -n 2p "$backup/pocketop-index.key") "$tmp/log")"

cd "$src"
done=1
[ "$bad" = 0 ] && echo "모두 통과"
exit "$bad"
