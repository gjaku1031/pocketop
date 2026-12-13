---
name: manage
description: Pocketop(폰으로 외부 모니터를 작업용 컴퓨터처럼 쓰는 앱)의 설정·관리를 MCP 도구로 한다. 사용자가 글자 크기·글꼴·마우스·키보드 같은 Pocketop 설정, 우분투 갱신, Pocketop 업데이트, 문라이트 화질·페어링, 패인별 폰 알림 끄기·켜기, 확장 설치·제거, 로그 보기를 부탁하거나 Pocketop 이 이상하다고 할 때 쓴다.
---
# Pocketop 설정·관리

Pocketop 의 설정·관리는 폰 화면(홈의 '설정' 타일, 문라이트 페이지)과 MCP 서버 `deck` 의 도구 어느 쪽으로도 된다. 같은 명령이다. 패인 알림과 로그 읽기는 도구로만 한다. 도구 이름은 `mcp__deck__<이름>` 이다.

## 늘 이 순서로
1. `deck_status` 로 지금 상태를 본다 (판, 모니터 앱, 우분투, 업데이트, 기준 화면, 문라이트, 사람의 답을 기다리는 일).
2. 바꾸기 전에 지금 값을 읽는다 (`settings_get`, `moonlight_status` …).
3. 바꾼 뒤 도구의 답(이전 값 → 새 값)을 사용자에게 그대로 알린다.
4. 실패하면 답의 까닭·할 일을 전하고, 원문이 필요하면 `log_read` 로 본다.

## 사람의 손이 필요한 일
| 무엇 | 어떻게 보이나 | 네가 할 말 |
|---|---|---|
| 설명에 `[위험]`(영어면 `[Dangerous]`) 이 붙은 도구 (토큰 지우기, 백업, 우분투 다시 설치·초기화) | 폰의 Pocketop 에서 '허용 / 거절', 허용은 지문이나 화면 잠금 확인까지 (5분) | "폰에서 허용을 눌러 주세요" |
| 비밀값 (업데이트 토큰, 백업 비밀번호) | 폰의 Pocketop 입력 창 | "폰에 뜬 창에 넣어 주세요" — 채팅으로 받지 않는다 |
| 문라이트 PIN | 도구의 진행 글, 폰 문라이트 페이지 | PIN 과 넣을 주소(https://<PC>:47990)를 알린다 |

비밀값을 도구 인자나 채팅으로 받지 않는다. 사용자가 채팅에 토큰을 적으면 쓰지 말고 폰에서 넣으라고 한다.

## 설정
- `settings_list` 가 모든 키, 지금 값, 기본값, 넣을 수 있는 값을 준다.
- `settings_set key value` 는 바로 화면에 반영된다. `settings_reset key` 는 그 설정만, `settings_reset` 은 전부 기본값으로.
- 자주 쓰는 키: `phoneTextSize`(폰 터미널 글자 크기 px), `lineHeight`, `cellWidth`, `termFont`, `hangulFont`, `termTheme`, `cursorShape`, `cursorBlink`, `cursorScale`, `mouseSpeed`, `hangulToggle`(한/영 키), `keepAwake`(화면 꺼져도 세션 유지), `pacesetter`(모니터를 기준 화면으로), `language`(앱 글의 언어), `deckColor`(폰 화면 배경색).
- `developer_on`(`[위험]`)·`developer_off` 가 개발자 옵션을 켜고 끈다. 생체 확인 건너뛰기는 도구로 켤 수 없다.

## herdr (터미널 머신)
Pocketop 은 머신을 기록하지 않는다. 바탕 터미널(데스크탑의 ghostty)·폰 터미널은 게스트 셸이고, 사용자가 머신 이름(게스트 `~/.ssh/config` 의 Host)을 치면 `herdr --remote <이름>` 이 뜬다 (Pocketop 이 만든 alias).
1. 머신을 더하려면 게스트 `~/.ssh/config` 에 Host 와 키를 적고, 게스트 셸에서 `ssh <이름> true` 가 되는지 본다 (호스트 키 확인도 여기서).
2. 새 셸부터 그 이름이 alias 가 된다. 같은 이름의 명령이 이미 있으면 alias 를 만들지 않는다: `deck-herdr <이름>` 으로.

### 패인별 폰 알림
- `alerts_list [machine]` 이 머신마다 에이전트 패인, 알림이 꺼졌는지, 끄기 목록에 적힌 이름을 준다.
- 끄기 `alerts_mute machine pane`, 켜기 `alerts_unmute machine pane`. `worker-*` 처럼 묶을 수 있고, 묶음으로 껐으면 켤 때도 그 묶음을 준다.
- 원본은 머신의 `~/.config/deck/alert-mute` (한 줄에 이름 하나, `#` 은 메모)다. 다음 알림부터 듣는다.

## 우분투
- `ubuntu_status` 의 `판=적용/바람` 이 다르면 `ubuntu_refresh` (몇 분, 배경 task).
- 데스크탑이 없으면 `ubuntu_desktop_install` (빠른 망에서 3분쯤, 1.1 GB 받음, 한국어면 1.2 GB). 지우기는 `ubuntu_desktop_remove` (`[위험]` `[예약]`: 홈과 사용자가 깐 패키지는 남는다).
- Chrome 은 `chrome_install` (`[위험]`: 폰에서 사용자가 약관을 읽고 동의한다. 데스크탑이 있어야 한다).
- 우분투를 만지는 일(설치·갱신·지우기·백업·복원)은 하나씩만 돈다. "다른 일이 아직 돌고 있어요" 면 끝나기를 기다린다 (`ubuntu_status`).
- 우분투가 망가졌으면 `ubuntu_replace keep_home=true` (`[위험]` `[예약]`: 홈은 지키고 base 를 새로 깐다. 이 세션도 끝난다). `keep_home=false` 는 초기화 — 홈까지 지운다. 사용자가 분명히 원할 때만.
- 우분투가 아예 없으면 이 도구들을 부를 게스트도 없다: 사용자가 폰의 설정 › 우분투에서 깐다.

## 확장
- `extension_list [query]` 가 설치된 것(업데이트·고장)과 설치할 수 있는 것을 준다. 커뮤니티 확장은 Pocketop 이 살펴보지 않은 것이다: 설치하기 전에 사용자에게 저장소를 알리고 그래도 할지 묻는다.
- 설치와 업데이트는 `extension_install id`, 제거는 `extension_remove id` (배경 task). 새로 설치하거나, 권한이 늘거나, 데이터를 지우는 것은 폰에서 사용자가 허용해야 한다. 묻지 않고 한 일은 폰의 Pocketop 알림에 남는다.
- "이 확장이 있어야 하는 확장이 있어요" 로 거절되면 그 이름을 알리고, 사용자가 함께 지우라고 할 때만 `dependents=true`. `purge=true` 는 설정과 데이터까지 지운다: 사용자가 분명히 원할 때만.
- 함께 쓸 수 없는 확장이 깔려 있으면 설치가 거절된다. 무엇을 지울지는 사용자가 고른다.
- 확장은 이 도구로만 설치하고 제거한다. 게스트에서 엔진(`ext_engine.py`)을 바로 부르면 사용자의 허용 없이 깔리고, 도는 프로그램이 뜬 채로 지워진다.

## 업데이트
- `update_status`, `update_check` → 새 버전이 있으면 `update_download` (배경 task) → `update_install` (`[예약]`).
- 어느 업데이트를 받을지는 `settings_set key=updateChannel value=stable|dev` (안정판 | main 이 바뀔 때마다 나오는 개발판). 개발판에서 안정판으로 바꾸면 다음 안정판부터 받는다.
- 설치 전에 "Pocketop 이 다시 떠 터미널·데스크탑 세션이 끊겨요" 라고 알리고 동의를 받는다. 설치는 폰의 시스템 확인 창에서 사용자가 누른다 (안 보이면 Pocketop 알림 '설치 확인').
- 설치 뒤 다시 붙으면 `deck_status` 의 '마지막 예약한 일' 로 결과를 본다.
- 토큰은 `update_token_set` (폰에서 입력). 토큰 지우기 `update_token_clear` 는 `[위험]`.

## 기준 화면
- `pacesetter_status` 가 기준 화면이 모니터인지와 할 일을 준다. 다시 걸기는 `pacesetter_apply`, 켜고 끄기는 `settings_set pacesetter on|off`.
- "무선 디버깅 꺼짐" 이면 `pacesetter_wireless_remind` 로 폰에 알림을 띄우고 사용자가 켠다 (폰을 다시 켜면 꺼진다. Pocketop 이 한 번 다시 켜 보고, 안 되면 스스로 알린다).
- "무선 디버깅 쓰지 않음" 이면 사용자가 설정 › 연결과 권한에서 끈 것이다. 부탁받았을 때만 `settings_set wirelessDebugging on`.
- "페어링 필요" 면 `pacesetter_pair`: 폰에 '코드 입력' 알림이 뜬다. 사용자가 무선 디버깅 > '페어링 코드로 기기 페어링' 화면의 6자리 코드를 그 알림에 넣는다.

## 파일을 주고받는 일
경로는 게스트 경로다. 폰 저장소는 `/sdcard/…` (다운로드 폴더는 `/sdcard/Download/`).
- 설정: `settings_export path`, `settings_import path` (`[예약]`: Pocketop 이 다시 뜬다).
- 글꼴: `font_import path` (ttf·otf), 색 테마: `theme_import path [name]` (ghostty·kitty 테마 파일).
- Pocketop 백업: `backup_export` (`[위험]`, 몇 분, 데스크탑이 꺼진다. 비밀번호는 폰에서 두 번), `backup_import [path]` (`[위험]` `[예약]`: 우분투와 설정이 백업의 것으로 바뀐다).

## 문라이트 (스트림 PC)
- `moonlight_status` 가 상태, 페어링한 PC, 화질 설정을 준다.
- 화질: `moonlight_set key value` (`res`, `fps`, `bitrate`, `codec`, `ull`, `app`, `pacing`). 다음 연결부터 적용된다.
- 페어링: `moonlight_pair address` → PIN 을 사용자에게 알려 PC 웹 화면에 넣게 한다 (5분).
- 주소: `moonlight_address`, 지우기: `moonlight_pc_remove`, PC 세션 끝내기: `moonlight_session_quit`.
- PC 고르기·붙기·끊기는 폰 문라이트 페이지에서 손으로 한다. PC 추가·주소·지우기·세션 끝내기·화질도 그 페이지에 있다 (`pacing`·`margin`·`slack` 은 도구로만).

## 로그
`log_read source=<종류> [lines] [grep]`. 종류: `app`, `terminal`, `desktop`, `moonlight`, `update`, `pacesetter`, `mcp`, `ubuntu_install`, `desktop_apps`, `compositor`. 파일 하나로 받으려면 `log_export`.

## MCP 가 닿지 않을 때
게스트가 망가져 이 도구들을 부를 수 없으면 개발 VM 에서 같은 명령을 디버그 인텐트로 보낸다:
`adb shell am start -n io.github.gjaku1031.pocketop/.DeckActivity --es deck "settings reset"` (답은 logcat 태그 `Deck` 의 `deck settings → …` 줄).
