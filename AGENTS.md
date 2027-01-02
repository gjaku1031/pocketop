# pocketop

폰 한 대로 외부 모니터를 작업용 컴퓨터처럼 쓰는 안드로이드 앱. 글·주석·커밋은 한국어, 식별자·명령·경로는 원문.
우분투는 가상 머신(AVF)에서 돈다. 우분투를 앱의 프로세스로 돌리던 옛 판(0.7.x 까지)은 태그 `v0.7.1` 과 가지 `072` 에만 있고, 여기에는 그 백업을 옮겨 오는 길만 남는다.

**읽을 것**
- 무엇을 왜: [docs/PRD.md](docs/PRD.md) ("결정 N" 은 그 안의 목록. 0.6.0 의 방향은 108~133, 0.7.0 은 134~140, 가상 머신만 남긴 것은 141). 거기 없는 번호와 물러난 문서는 [docs/history/README.md](docs/history/README.md).
- 코드를 고치기 전에: 앱의 구조 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), 가상 머신 [docs/avf/DESIGN.md](docs/avf/DESIGN.md) (짓는 법은 [vm/README.md](vm/README.md)), 낱말 [GLOSSARY.md](GLOSSARY.md), 쓰는 법과 리뷰 기준 [CODING_STANDARDS.md](CODING_STANDARDS.md).
- 폰에서 확인하는 법 [docs/DEBUGGING.md](docs/DEBUGGING.md), PR [CONTRIBUTING.md](CONTRIBUTING.md).
- `ADR-번호` 는 [docs/adr](docs/adr/README.md) 의 표, `F-번호` 는 [docs/FINDINGS.md](docs/FINDINGS.md). 주석의 `#번호` 와 여기 없는 `docs/`·`tools/` 파일은 이전 비공개 저장소의 것이고, 이 저장소의 이슈가 아니다.

**같이 고칠 것**
- 모든 기능은 명령 `pocketop <묶음> <동작>` 으로 닿는다 ([ADR-0070](docs/adr/0070-command-line-and-grades.md)). 기능을 더하거나 바꾸면 명령과 `docs/FEATURES.md` 의 줄을 같이 고치고, `tools/dev/commands-doc.sh` 로 `docs/COMMANDS.md` 를 다시 만든다 (손으로 고치지 않는다).
- 남의 코드·글꼴·아이콘·소리를 들이거나 판을 바꾸면 `docs/third-party.md` 와 `NOTICE`. 상류 파일을 처음 고칠 때는 첫머리에 "Pocketop 이 고친 파일" 을 적는다.
- 남의 결함이나 제약을 막아 두는 것(고쳐 싣기, 피해 가기)을 만들거나 지우면 [막아 둔 것의 장부](docs/UPSTREAM.md)와 그 코드의 `UPSTREAM.md U-번호` (검사: `tools/ci/upstream-ledger-check.py`). 판을 내기 전에는 `tools/upstream/watch.py` 로 상류가 바뀌었는지 본다.

**보이는 글** (자세히: [CODING_STANDARDS.md](CODING_STANDARDS.md#사용자에게-보이는-글))
- Java 에 박지 않는다. `res/values/strings.xml`(영어)과 `res/values-ko/strings.xml`(한국어)에 같은 이름으로 넣고 `Texts.get(R.string.이름)`. 로그는 한국어 그대로.
- 터미널에 찍히는 글은 언어 설정과 상관없이 영어만, 폰 화면의 글은 폰의 언어 (PRD 결정 128). 우분투에 담기는 스크립트(`guest/`, `vm/system`, `vm/session`)는 `t "한국어" "English"` 로 둘 다 준다.
- 말투와 용어는 [docs/WRITING.md](docs/WRITING.md). 검사: `tools/ci/` 의 `hangul-check.py`, `guest-hangul-check.py`, `writing-check.py`.

**개인 정보와 커밋**
- 개인 정보는 저장소·이슈·PR 어디에도 적지 않는다. 시험과 예시에는 문서용 주소(`192.0.2.x`, `example.com`)와 지어낸 이름을 쓴다. 검사는 `tools/privacy-check` (쓰는 법은 머리 설명), 지나가도 되는 것은 `tools/privacy-check-allow.txt`.
- 저장소를 받으면 한 번 `git config core.hooksPath tools/git-hooks`: 커밋·커밋 글·push 전에 그 검사가 돈다. GitHub 에 글을 올릴 때는 `gh` 대신 `tools/gh` (인자는 같다): 올리기 전에 같은 검사를 한다.
- 이슈마다 브랜치, 한국어 제목, `git commit -s` (DCO), 도구 꼬리말 없음.

**시험**
- 단위 시험은 `tools/dev/unit-test.sh`. 저장소 밖 설정에 빌드 PC 를 적어 두면 그리로 보내고, 없으면 이 기계에서 돈다 (그 파일 머리 설명). 그 밖의 시험과 검사는 `.github/workflows/` 에 있는 명령 그대로.
