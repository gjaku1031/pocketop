#!/usr/bin/python3
"""워크플로의 공개 저장소 규칙 검사 (.github/workflows/*.yml). 공개 전 점검(go-public)에서 나온 둘과 캐시 하나, 태그의 시험 하나를 지킨다.

1. runner: self-hosted 를 고르는 runs-on 은 모두
       ${{ github.event.repository.private && fromJSON('[..."self-hosted"...]') || '<GitHub-hosted 이름>' }}
   꼴이어야 한다 (앞에 `github.ref_type == 'tag' && '<hosted>' || (` … `)` 를 두르는 것은 된다).
   공개 저장소에서는 private 가 false 라 늘 뒤의 GitHub-hosted 가 고른다. 공개 저장소의 self-hosted runner 는
   남이 보낸 PR 의 코드를 그 기계에서 돌리게 된다. 맨 `runs-on: self-hosted` 나 다른 식은 실패.
2. 릴리스 키: secrets.POCKETOP_RELEASE_* 는 pull_request 실행에 닿지 않아야 한다. PR 의 APK 는 아티팩트로 올라가고
   공개 저장소의 아티팩트는 누구나 받는다 (리뷰 전 코드에 정식 서명을 주지 않는다, ADR-0039). 그 시크릿을 쓰는 단계는
     - 그 단계(또는 job)의 if: 에 github.event_name == 'push' / 'workflow_dispatch' 를 요구하거나 != 'pull_request' 가 있거나,
     - 그 줄의 식이 `github.event_name != 'pull_request' && secrets.… || ''` 꼴이어야 한다.
3. gradle 캐시: gradle/actions/setup-gradle 단계는 `cache-read-only: ${{ github.event_name == 'pull_request' }}` 를 둔다.
   main push·손 실행(060·rc 브랜치)은 캐시를 쓰고 PR 은 읽기만 한다. 기본값(기본 브랜치에서만 씀)이면 손 실행이 매번
   의존성을 전부 새로 받아 Maven Central 이 429 를 돌려준다 (rc5). 빼거나 다른 식이면 실패.
4. 태그의 시험: 태그 실행은 main 에서 초록이었던 시험을 다시 돌지 않는다 (preflight 의 tests=false). preflight 가 있는 워크플로에서
   시험 스크립트(*test*.sh·py)를 돌리는 단계는 그 단계나 job 의 if: 에 `needs.preflight.outputs.tests != 'false'` 를 두거나,
   결과를 캐시해 두고 맞을 때만 건너뛴다 (cache-hit != 'true'). `== 'true'` 는 실패: 답이 비면 시험을 도는 쪽이어야 한다.

YAML 을 읽지 않고 줄과 들여쓰기로 본다 (CI 기계에 PyYAML 이 없어도 돈다). 워크플로는 이 저장소의 꼴(단계는 `      - `)을 따른다.
usage: tools/ci/workflow-check.py [--selftest] [워크플로 파일…]   어긋나면 1
"""
import re
import sys
from pathlib import Path

HOSTED = r"'(ubuntu-latest|ubuntu-24\.04|ubuntu-24\.04-arm|ubuntu-22\.04-arm)'"
SELF = r"fromJSON\('\[[^\]]*\"self-hosted\"[^\]]*\]'\)"
GOOD_RUNS_ON = re.compile(r"(?<![!\w.])github\.event\.repository\.private && " + SELF + r" \|\| " + HOSTED)
SECRET = re.compile(r"secrets\.POCKETOP_RELEASE_\w+")
GUARDED_EXPR = re.compile(r"\$\{\{ github\.event_name != 'pull_request' && secrets\.POCKETOP_RELEASE_\w+ \|\| '' \}\}")
SETUP_GRADLE = re.compile(r"uses:\s*gradle/actions/setup-gradle@")
GRADLE_RO = "cache-read-only: ${{ github.event_name == 'pull_request' }}"
TEST_RUN = re.compile(r"[\w-]*test[\w-]*\.(sh|py)\b")
TEST_IF = re.compile(r"needs\.preflight\.outputs\.tests != 'false'|\.outputs\.cache-hit != 'true'")
GUARDED_IF = re.compile(r"github\.event_name == '(push|workflow_dispatch)'|github\.event_name != 'pull_request'")


def blocks(lines, indent):
    """그 들여쓰기에서 `- ` 로 시작하는 항목(단계)마다 (첫 줄 번호, 줄들)"""
    out, cur, start = [], None, 0
    for i, line in enumerate(lines, 1):
        stripped = line.lstrip(" ")
        depth = len(line) - len(stripped)
        if stripped.startswith("- ") and depth == indent:
            if cur is not None:
                out.append((start, cur))
            cur, start = [line], i
        elif cur is not None:
            if stripped and depth <= indent - 2 and not stripped.startswith("#"):
                out.append((start, cur))
                cur = None
            else:
                cur.append(line)
    if cur is not None:
        out.append((start, cur))
    return out


def jobs(lines):
    """jobs: 아래 job 마다 (이름, 첫 줄 번호, 줄들)"""
    out, cur, name, start, inside = [], None, None, 0, False
    for i, line in enumerate(lines, 1):
        if line.startswith("jobs:"):
            inside = True
            continue
        if not inside:
            continue
        m = re.match(r"  ([A-Za-z0-9_-]+):\s*$", line)
        if m:
            if cur is not None:
                out.append((name, start, cur))
            name, start, cur = m.group(1), i, [line]
        elif cur is not None:
            cur.append(line)
    if cur is not None:
        out.append((name, start, cur))
    return out


def job_if(job_lines):
    """job 머리의 if: (steps: 앞까지)"""
    head = []
    for line in job_lines[1:]:
        if line.startswith("    steps:"):
            break
        head.append(line)
    return "\n".join(l for l in head if l.startswith("    if:") or l.startswith("      ")) if any(l.startswith("    if:") for l in head) else ""


def check_text(name, text):
    """한 워크플로의 어긋남 목록"""
    bad = []
    lines = text.split("\n")
    for i, line in enumerate(lines, 1):
        m = re.match(r"\s*runs-on:\s*(.*)$", line)
        if not m:
            continue
        value = m.group(1)
        if "self-hosted" in value and not GOOD_RUNS_ON.search(value):
            bad.append(f"{name}:{i}: self-hosted 를 고르는 runs-on 이 'github.event.repository.private && … || <hosted>' 꼴이 아니다")
        if "self-hosted" in value and value.count("self-hosted") != len(GOOD_RUNS_ON.findall(value)):
            bad.append(f"{name}:{i}: self-hosted 가 private 갈래 밖에도 있다")
    all_jobs = jobs(lines)
    has_preflight = any(job == "preflight" for job, _, _ in all_jobs)
    for job, job_start, job_lines in all_jobs:
        jif = job_if(job_lines)
        for start, step in blocks(job_lines, 6):
            body = "\n".join(step)
            if SETUP_GRADLE.search(body) and not any(l.strip() == GRADLE_RO for l in step):
                bad.append(f"{name}: job {job}: setup-gradle 단계에 '{GRADLE_RO}' 가 없다")
            step_if = "\n".join(l for l in step if re.match(r"\s*(- )?if:", l))
            runs = any(re.match(r"\s*(- )?run:", l) for l in step)   # 캐시 키의 hashFiles 에도 시험 이름이 나온다
            code = "\n".join(l for l in step if not l.lstrip().startswith(("#", "- name:"))) if runs else ""
            if has_preflight and TEST_RUN.search(code) and not TEST_IF.search(step_if) and not TEST_IF.search(jif):
                bad.append(f"{name}:{job_start + start - 1}: job {job}: 시험 단계에 \"if: needs.preflight.outputs.tests != 'false'\" 가 없어 태그에서 또 돈다")
            if not SECRET.search(body):
                continue
            if GUARDED_IF.search(step_if) or GUARDED_IF.search(jif):
                continue
            for line in step:
                if SECRET.search(line) and not GUARDED_EXPR.search(line):
                    bad.append(f"{name}: job {job}: 릴리스 키 시크릿이 pull_request 에 닿는다: {line.strip()}")
    return bad


def selftest():
    good = """jobs:
  preflight:
    runs-on: ubuntu-latest
    steps:
      - run: tools/ci/ci-plan.sh --selftest
  t:
    needs: preflight
    if: needs.preflight.outputs.tests != 'false'
    runs-on: ubuntu-latest
    steps:
      - run: bash tools/rootfs/job-test.sh
  a:
    runs-on: ${{ github.event.repository.private && fromJSON('["self-hosted","linux","x64"]') || 'ubuntu-latest' }}
    steps:
      - name: 키
        if: github.event_name != 'pull_request'
        env:
          K: ${{ secrets.POCKETOP_RELEASE_KEYSTORE_B64 }}
        run: true
      - name: 묶기
        env:
          P: ${{ github.event_name != 'pull_request' && secrets.POCKETOP_RELEASE_KEY_PASSWORD || '' }}
        run: true
      # 캐시
      - uses: gradle/actions/setup-gradle@v4
        with:
          cache-read-only: ${{ github.event_name == 'pull_request' }}
  b:
    runs-on: ${{ github.ref_type == 'tag' && 'ubuntu-latest' || (github.event.repository.private && fromJSON('["self-hosted","linux","x64"]') || 'ubuntu-24.04-arm') }}
    steps:
      # 아래 단계의 주석에 other-test.sh 가 있어도 된다
      - name: 시험
        if: needs.preflight.outputs.tests != 'false'
        run: tools/link-test.sh
      - uses: actions/cache@v4
        with:
          key: ${{ hashFiles('tools/test.sh') }}
      - name: 캐시한 시험
        if: steps.cache.outputs.cache-hit != 'true'
        run: |
          tools/test.sh
      - name: push 에서만
        if: github.event_name == 'push' && !github.event.repository.fork
        env:
          K: ${{ secrets.POCKETOP_RELEASE_KEY_ALIAS }}
        run: true
"""
    assert check_text("good", good) == [], check_text("good", good)
    cases = {
        "맨 self-hosted": good.replace("${{ github.event.repository.private && fromJSON('[\"self-hosted\",\"linux\",\"x64\"]') || 'ubuntu-latest' }}", "self-hosted"),
        "뒤집힌 갈래": good.replace("github.event.repository.private && fromJSON", "!github.event.repository.private && fromJSON"),
        "가드 없는 키": good.replace("        if: github.event_name != 'pull_request'\n", ""),
        "gradle 캐시 기본값": good.replace("        with:\n          cache-read-only: ${{ github.event_name == 'pull_request' }}\n", ""),
        "gradle 캐시 늘 씀": good.replace("cache-read-only: ${{ github.event_name == 'pull_request' }}", "cache-read-only: false"),
        "가드 없는 식": good.replace("${{ github.event_name != 'pull_request' && secrets.POCKETOP_RELEASE_KEY_PASSWORD || '' }}", "${{ secrets.POCKETOP_RELEASE_KEY_PASSWORD }}"),
        "태그에서 또 도는 시험": good.replace("        if: needs.preflight.outputs.tests != 'false'\n", ""),
        "답이 비면 건너뛰는 시험": good.replace("        if: needs.preflight.outputs.tests != 'false'\n", "        if: needs.preflight.outputs.tests == 'true'\n"),
        "가드 없는 시험 job": good.replace("    if: needs.preflight.outputs.tests != 'false'\n    runs-on", "    runs-on"),
    }
    for what, text in cases.items():
        assert check_text(what, text), what
    print("workflow-check 자체 시험: 됨")


def main(argv):
    if argv[:1] == ["--selftest"]:
        selftest()
        argv = argv[1:]
        if not argv:
            return 0
    root = Path(__file__).resolve().parents[2]
    files = [Path(a) for a in argv] or sorted((root / ".github/workflows").glob("*.yml"))
    if not files:
        print("workflow-check: 볼 워크플로가 없다", file=sys.stderr)
        return 2
    bad = []
    for f in files:
        bad += check_text(str(f.relative_to(root)) if f.is_absolute() else str(f), f.read_text(encoding="utf-8"))
    for b in bad:
        print(b)
    print(f"workflow-check: 워크플로 {len(files)}개, 어긋남 {len(bad)}건")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
