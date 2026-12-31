#!/bin/bash
# F-30 검사 (#261): 우분투 트리(files/linuxfs·그 형제·가져오기 stage)를 다루는 앱 코드에서 Java 로 폴더를 나열하지 않는다.
# java.io.File 의 list()·listFiles() 는 이름을 String 으로 만들다 UTF-8 이 아닌 이름에서 debuggable 빌드의 CheckJNI 가
# 프로세스째 abort 한다 (F-30, 11-30 백업 내보내기·시험 풀기). java.nio 의 Files.list·Files.walk 는 abort 하지 않지만
# Path → File 로 바꾸면 그 이름을 잃는다. 우분투 트리는 셸(guest/Trees)·게스트 tar(backup/GuestTar)로 다룬다.
#
# 보는 파일: android/app/src/{main,hook,avf} 의 .java·.kt 가운데 guest·backup 패키지(io/github/gjaku1031/pocketop/guest/, backup/)에 있거나 글에 linuxfs·stage 가 있는 것.
# 그 안의 나열 호출(.list( .listFiles( Files.walk( Files.list()은 허용 목록 tools/ci/f30-allow.txt 에 있어야 한다:
#   우분투 트리가 아닌 폴더(/sys, shared_prefs, 앱이 이름을 지은 폴더)만. 주석 줄(*, //, /*로 시작)은 보지 않는다.
# usage: tools/ci/f30-check.sh [저장소 폴더 (기본 이 저장소)]   위반이면 1
#        tools/ci/f30-check.sh --selftest                      위반 예시 파일에서 실패하는지 (임시 폴더)
set -euo pipefail
RE='\.list(Files)?[[:space:]]*\(|Files\.(walk|list)[[:space:]]*\('
SRC=android/app/src/main
SOURCES=("$SRC" android/app/src/hook android/app/src/avf)   # 두 판이 쓰는 것과 한쪽 판의 것
ALLOW=tools/ci/f30-allow.txt

trim() { local s=$1; s=${s#"${s%%[![:space:]]*}"}; printf '%s' "${s%"${s##*[![:space:]]}"}"; }

check() {
  local root=$1 f n line t key bad=0
  local -A allowed=() used=()
  while IFS= read -r line || [ -n "$line" ]; do
    line=$(trim "$line")
    [ -z "$line" ] || [[ $line == \#* ]] || allowed[$line]=1
  done < "$root/$ALLOW"
  local -a files
  mapfile -t files < <(cd "$root" && for f in "${SOURCES[@]}"; do [ ! -d "$f" ] || echo "$f"; done | xargs -r -I{} find {} -type f \( -name '*.java' -o -name '*.kt' \) | sort)
  for f in "${files[@]}"; do
    [[ $f == */io/github/gjaku1031/pocketop/guest/* || $f == */io/github/gjaku1031/pocketop/backup/* ]] || grep -qE 'linuxfs|\bstage\b' "$root/$f" || continue
    while IFS=: read -r n line; do
      t=$(trim "$line")
      [[ $t == \** || $t == //* || $t == /\** ]] && continue
      key="$f: $t"
      if [ -n "${allowed[$key]:-}" ]; then used[$key]=1; continue; fi
      [ "$bad" = 1 ] || echo "F-30: 우분투 트리를 다루는 코드에서 Java 로 폴더를 나열함 (docs/FINDINGS.md F-30):"
      echo "  $f:$n: $t"
      bad=1
    done < <(grep -nE "$RE" "$root/$f" || true)
  done
  for key in "${!allowed[@]}"; do
    [ -n "${used[$key]:-}" ] || echo "f30-check.sh: 경고: 허용 목록의 줄이 코드에 없음 (지워도 됨): $key" >&2
  done
  if [ "$bad" = 1 ]; then
    echo "우분투 트리면 셸(guest/Trees)·게스트 tar(backup/GuestTar)로 바꾼다. 우분투 트리가 아닌 폴더(이름을 앱이 지음)면"
    echo "$ALLOW 에 '<파일>: <줄(앞뒤 공백 뺀 그대로)>' 과 바로 위 주석 줄에 까닭을 더한다."
    return 1
  fi
  echo "F-30 검사 통과 (${#files[@]}개 파일, 허용 ${#used[@]}줄)"
}

selftest() {
  local t; t=$(mktemp -d); trap 'rm -rf "$t"' RETURN
  local g=$t/$SRC/java/io/github/gjaku1031/pocketop/guest o=$t/$SRC/java/io/github/gjaku1031/pocketop/other
  mkdir -p "$g" "$o" "$t/tools/ci"
  # 위반 예시: 11-30 시험 풀기가 앞 시험의 stage 를 Java 로 지우다 abort 한 꼴
  cat > "$g/Bad.java" <<'J'
class Bad {
    /** 주석의 File.list() 는 보지 않는다 */
    static void wipe(java.io.File stage) {
        // stage.list() 도 주석이면 보지 않는다
        for (String k : stage.list()) new java.io.File(stage, k).delete();
    }
}
J
  cat > "$o/Walk.java" <<'J'
class Walk { static Object w(java.nio.file.Path p) throws Exception { return java.nio.file.Files.walk(p.resolve("linuxfs")); } }
J
  cat > "$o/Logs.java" <<'J'
class Logs { static java.io.File[] l(java.io.File d) { return d.listFiles(); } }
J
  : > "$t/$ALLOW"
  local out
  if out=$(check "$t" 2>&1); then echo "selftest: 위반 예시가 통과함" >&2; echo "$out" >&2; exit 1; fi
  grep -qF "Bad.java:5: for (String k : stage.list())" <<<"$out" || { echo "selftest: guest 패키지의 stage.list() 를 못 잡음" >&2; echo "$out" >&2; exit 1; }
  grep -qF "Walk.java:1:" <<<"$out" || { echo "selftest: linuxfs 를 다루는 다른 패키지의 Files.walk 를 못 잡음" >&2; echo "$out" >&2; exit 1; }
  ! grep -qE "Logs.java|Bad.java:[24]:" <<<"$out" || { echo "selftest: 범위 밖 파일이나 주석을 잡음" >&2; echo "$out" >&2; exit 1; }
  printf '# 시험\n%s\n%s\n' "$SRC/java/io/github/gjaku1031/pocketop/guest/Bad.java: for (String k : stage.list()) new java.io.File(stage, k).delete();" \
    "$SRC/java/io/github/gjaku1031/pocketop/other/Walk.java: class Walk { static Object w(java.nio.file.Path p) throws Exception { return java.nio.file.Files.walk(p.resolve(\"linuxfs\")); } }" > "$t/$ALLOW"
  out=$(check "$t" 2>&1) || { echo "selftest: 허용 목록에 넣어도 실패함" >&2; echo "$out" >&2; exit 1; }
  echo "$SRC/java/io/github/gjaku1031/pocketop/guest/Gone.java: x.list();" >> "$t/$ALLOW"
  out=$(check "$t" 2>&1) || { echo "selftest: 코드에 없는 허용 줄로 실패함 (경고만이어야)" >&2; exit 1; }
  grep -qF "경고: 허용 목록의 줄이 코드에 없음" <<<"$out" || { echo "selftest: 코드에 없는 허용 줄을 경고하지 않음" >&2; exit 1; }
  echo "f30-check.sh selftest 통과"
}

case "${1:-}" in
  --selftest) selftest ;;
  "") check "$(cd "$(dirname "$0")/../.." && pwd)" ;;
  *) check "$1" ;;
esac
