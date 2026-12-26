# pocketop

폰 한 대로 외부 모니터를 작업용 컴퓨터처럼 쓰는 안드로이드 앱. 글·주석·커밋은 한국어, 식별자·명령·경로는 원문.

- 무엇을 왜 만드는지: [docs/PRD.md](docs/PRD.md) ("결정 N" 은 그 안의 결정 목록). 0.6.0 의 방향은 결정 108~133, 0.7.0 은 134~140. 기획서에 없는 번호는 [docs/history/README.md](docs/history/README.md) 에 있다.
- 모든 기능은 명령 `pocketop <묶음> <동작>` 으로 닿는다 ([ADR-0070](docs/adr/0070-command-line-and-grades.md)). 기능을 더하거나 바꾸면 명령과 `docs/FEATURES.md` 의 줄을 같이 고친다. `docs/COMMANDS.md` 는 선언에서 만드는 파일이다: 명령을 고친 뒤 `tools/dev/commands-doc.sh`.
- 개인 정보는 저장소·이슈·PR 어디에도 적지 않는다. 검사 도구와 쓰는 법: `tools/privacy-check` 의 머리 설명, 지나가도 되는 것은 `tools/privacy-check-allow.txt`.
  시험과 예시에는 문서용 주소(`192.0.2.x`, `example.com`)와 지어낸 이름을 쓴다.
- 저장소를 받으면 한 번: `git config core.hooksPath tools/git-hooks`. 커밋·커밋 글·push 전에 위 검사가 돈다.
- GitHub 에 글을 올릴 때는 `gh` 대신 `tools/gh` (인자는 같다). 올리기 전에 같은 검사를 한다.
- 커밋: 이슈마다 브랜치, 한국어 제목, `git commit -s` (DCO), 도구 꼬리말 없음.
- 남의 코드·글꼴·아이콘·소리를 들이거나 판을 바꾸면 `docs/third-party.md` 와 `NOTICE` 를 같이 고친다. 상류 파일을 처음 고칠 때는 첫머리에 "Pocketop 이 고친 파일" 을 적는다.
- 게스트 훅에 고침·우회를 얹거나 지우면 [docs/UPSTREAM.md](docs/UPSTREAM.md) 의 표와 코드 머리의 `UPSTREAM.md U-번호` 를 같이 고친다 (검사: `tools/ci/upstream-ledger-check.py`). 판을 내기 전에는 `tools/upstream/watch.py` 로 상류가 바뀌었는지 본다.
- 화면 글의 말투와 용어는 [docs/WRITING.md](docs/WRITING.md) (검사: `tools/ci/writing-check.py`).
- 사용자에게 보이는 글은 Java 에 박지 않는다: `res/values/strings.xml`(영어)과 `res/values-ko/strings.xml`(한국어)에 같은 이름으로 넣고 `Texts.get(R.string.이름)` 으로 꺼낸다. 로그는 한국어 그대로. 검사: `tools/ci/hangul-check.py`.
  **터미널 글은 영어만** (PRD 결정 128): `pocketop` 명령의 답·도움말·오류와 게스트 스크립트가 터미널에 찍는 글은 언어 설정과 상관없이 영어다. 폰 화면의 글(허용 창·알림·홈, 설치 단계)은 폰의 언어. 가름은 "터미널에 찍히는가". 명령 코어는 `Texts.inTerminal`/`Texts.onPhone` 으로 고른다.
  게스트 스크립트(`guest/`)의 글은 `t "한국어" "English"` 로 둘 다 준다 (앱이 돌리는 설치 스크립트는 `POCKETOP_LANG` 이 한국어면 한 줄에 두 언어(한국어 U+001F 영어)를 내고 앱이 화면엔 한국어·터미널엔 영어를 고른다. 터미널에만 찍는 것은 늘 영어). 검사: `tools/ci/guest-hangul-check.py`.
- 단위 시험: `tools/dev/unit-test.sh`. 저장소 밖 설정에 빌드 PC 를 적어 두면 그리로 보내고, 없으면 이 기계에서 돈다 (그 파일 머리 설명). 그 밖의 시험과 검사는 `.github/workflows/` 에 있는 명령 그대로.
- 주석의 `#번호` 와 여기 없는 `docs/`·`tools/` 파일은 이전 비공개 저장소의 것이다. 이 저장소의 이슈가 아니다. `ADR-번호` 는 [docs/adr](docs/adr/README.md) 의 표(대체된 것은 태그 `v0.6.0` 의 원문으로 잇는다), `F-번호` 는 [docs/FINDINGS.md](docs/FINDINGS.md) 에 있고, 거기 없는 번호는 옮기지 않은 것이다.
- 코드를 고치기 전에 볼 것: 구조 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), 낱말 [GLOSSARY.md](GLOSSARY.md), 쓰는 법과 리뷰 기준 [CODING_STANDARDS.md](CODING_STANDARDS.md). 폰에서 확인하는 법은 [docs/DEBUGGING.md](docs/DEBUGGING.md), PR 은 [CONTRIBUTING.md](CONTRIBUTING.md).
