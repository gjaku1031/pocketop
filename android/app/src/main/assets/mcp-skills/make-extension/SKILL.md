---
name: make-extension
description: Pocketop 홈의 타일·위젯이나 작은 확장을 만들고, 고치고, 지운다. 사용자가 "누르면 …하는 타일 만들어 줘", "홈에 …을 보여 줘", "내가 만든 타일을 고쳐 줘" 처럼 부탁할 때 쓴다.
---
# Pocketop 타일·위젯·작은 확장 만들기

확장은 폴더 하나다: `extension.json`(무엇을 붙이고 무엇을 쓰는지)과 `bin/` 의 스크립트. 우분투에 만들어 `extension_make` 로 넘기면 Pocketop 이 검사하고, 맞으면 사용자가 폰에서 허용한 뒤 홈에 생긴다.

## 차례
1. **무엇을 만들지 정한다.** 사람은 홈에 있는 것을 모두 "타일" 이라 부른다. 값을 보여 주는 것은 **위젯**, 눌러서 무엇을 하는 것은 **타일**로 만든다. 하나만 있어도 된다. 위젯도 `tap` 으로 누를 수 있으니, 값을 보이는 것이면 위젯 하나면 된다. 부탁으로 알 수 있으면 묻지 않는다. 정할 수 없는 것만 한두 가지 묻는다 (누르면 무엇이 열리나, 무엇을 얼마나 자주 보이나).
2. **폴더를 만든다**: `~/pocketop-extensions/<이름>/`. 아래 본보기 가운데 가까운 것을 베껴 고친다. 이 폴더에는 확장에 드는 파일만 둔다 (`.git`, 임시 파일, 링크를 두지 않는다).
3. **스크립트를 먼저 돌려 본다** (아래 "돌려 보기"). 글이 맞게 나오는지, 위젯이면 2초 안에 0 으로 끝나는지 본다.
4. "폰에서 확인하고 허용을 눌러 주세요" 라고 알린 뒤 `extension_make path=~/pocketop-extensions/<이름>` 을 부른다 (`~` 를 그대로 써도 된다). 틀린 곳이 있으면 묻지 않고 그 자리를 답한다: 고쳐서 다시 부른다.
5. 설치되면 무엇이 어디에 생겼는지 한 줄로 알린다. 거절했으면 다시 부르지 말고 무엇을 바꿀지 묻는다.

## 고치기와 지우기
- **고치기**: 폴더의 파일을 고치고 `version` 을 올린 뒤(1.0.0 → 1.0.1) `extension_make` 를 다시 부른다. 같은 판 번호로는 바뀌지 않는다. `id` 와 타일·위젯·설정의 `id` 를 그대로 두어야 홈의 자리와 설정값이 이어진다.
- 새로 요구하는 권한과 명령이 없으면 사용자는 '허용' 만 누른다. 늘면 지문이나 화면 잠금도 확인한다. `extension.json` 에 적힌 명령 줄이 한 글자라도 바뀌면 늘어난 것이다: 자주 바꿀 값은 명령 줄이 아니라 스크립트나 설정에 둔다.
- 폴더가 없어졌으면 깔려 있는 것을 베껴 온다: `/opt/pocketop/ext/my.<이름>/<판>/`. 거기 있는 파일을 바로 고치지 않는다.
- **지우기**: `extension_remove id=my.<이름>`. 무엇을 만들었는지는 `extension_list` 의 "내가 만든 것"(영어면 "Made by me") 으로 안다.

## extension.json
꼭 있어야 하는 것은 본보기에 다 있다. 바꿀 것만 적는다.

| 항목 | 규칙 |
|---|---|
| `id` | `my.<이름>`. 이름은 소문자·숫자·`-`. 다른 꼴은 받지 않는다. 남의 확장의 id 를 쓸 수 없다 |
| `name`, `summary`, 모든 `label`·`sub` | 글자열이 아니라 언제나 `{ "en": "…", "ko": "…" }`. `en` 은 꼭 있어야 한다. 이름 40자, 요약 80자, 타일의 `label` 24자·`sub` 40자까지. 이름은 `Pocketop` 으로 시작할 수 없다 |
| `author`, `license`, `minAppVersion`, `platforms` | 본보기에 적힌 그대로 둔다 |
| `needs.ubuntu` | 보통 `base`. 데스크탑의 창을 여는 것이면 `desktop` |
| `permissions` | 아무것도 없으면 `{}`. 우분투 패키지를 쓰면 `"apt": ["nano"]`, 인터넷을 쓰면 `"network": true` |
| `tiles` | 8개까지 |
| `widgets` | 16개까지 |
| `settings` | 32개까지 |

명령은 글자열의 배열이다. 셸을 거치지 않아 `~`, `$HOME`, `|`, `&&` 가 풀리지 않는다: 그런 것은 `bin/` 의 스크립트에 쓰고 이름으로 부른다 (`["bin/todo"]` 가 아니라 `["todo", "edit"]`). `bin/` 은 확장의 명령이 도는 동안 PATH 맨 앞에 있다.

### 타일
`{ "id", "icon", "label", "sub"(없어도 됨), "action" }`. `action` 은 하나만:

| 꼴 | 누르면 |
|---|---|
| `{ "terminal": […] }` | 폰 터미널에서 돈다. 글자 화면이 있는 프로그램에. 명령이 끝나면 화면이 닫히니, 결과를 읽어야 하면 끝에 `read -r _` 를 둔다 |
| `{ "guest": […] }` | 화면 없이 돈다. 데스크탑이 떠 있으면 거기에 창을 열 수 있다. 결과는 `pocketop-ext notify` 로 알린다 |
| `{ "monitor": { "cmd": […] } }` | 데스크탑 없이 그 프로그램 하나가 모니터를 채운다 |

아이콘은 `nf:<16진 코드>` (Nerd Font 의 Font Awesome 자리): `f120` 터미널, `f040` 연필, `f046` 체크, `f017` 시계, `f0f3` 종, `f0ac` 지구, `f0c2` 구름, `f001` 음악, `f07b` 폴더, `f15c` 문서, `f233` 서버, `f0e4` 계기판, `f0e7` 번개, `f0f4` 커피, `f188` 벌레, `f021` 새로고침. 여기 없는 Nerd Font 코드도 된다. 글꼴에 없는 코드는 검사에 걸리지 않고 그림만 안 보이니, 확실하지 않으면 위에서 고른다.

### 위젯
`{ "id", "slot", "shape", "source": { "cmd": […] }, "every": 초, "label", "tap": 타일의 action 과 같은 꼴 }`

- `slot`: `deck-side` 폰 홈의 오른쪽 칸(보통 이것), `deck-top` 폰의 머리줄, `desktop-bar-end` 데스크탑 막대.
- `label` 은 값 앞에 작고 흐리게 보인다. 값에 같은 말을 또 적지 않는다: `label` 이 "CPU 온도" 면 값은 `41°C` 만. `bars`·`list` 에서는 줄마다 적은 `label` 이 대신 보인다.
- `every`: 5 이상(초), 적지 않으면 30. 온도처럼 빨리 변하면 10, 파일이나 저장 공간은 60, 인터넷에서 받으면 600 이상. 홈이 보이고 우분투가 켜져 있을 때만 돈다.
- 명령은 표준 출력에 한 번 쓰고 **2초 안에** 0 으로 끝난다. 실패나 빈 출력이 세 번 이어지면 멈추니, 보일 것이 없을 때도 `—` 을 내고 0 으로 끝낸다. 오래 걸리는 것은 받아 둔 값을 `$POCKETOP_EXT_STATE` 에 두고 그것을 보인다.

| `shape` | 명령이 내는 것 |
|---|---|
| `text` 글 한 줄 (스무 글자쯤) | `41°C`. 색을 넣으려면 `{"text": "41°C", "tone": "warn"}` |
| `bar` 막대 | `{"value": 0.42, "text": "42%"}` |
| `graph` 지난 값 60개를 이은 선 | `bar` 와 같다. 한 번에 값 하나만 내면 앱이 잇는다 |
| `bars` 막대 4개까지, `list` 8줄까지 | `{"items": [{"label": "디스크", "value": 0.2, "text": "46G"}]}` (`list` 는 `value` 를 그리지 않는다) |
| `chip` 아이콘과 짧은 글 | `{"icon": "nf:f0e4", "text": "41°"}` |

`value` 는 0~1 의 수만 된다(넘으면 실패): 20~100도라면 `(t-20)/80` 을 내고 글은 `text` 에 적는다. `tone` 은 `ok`·`warn`·`bad`·`muted` 이고 맨 바깥이나 `items` 의 줄마다 적는다. `deck-top` 은 `text`·`icon`·`chip` 만 그린다.

### 폰의 값
우분투에서 폰의 값이 꽤 읽힌다. 폰마다 다르니 **만들기 전에 이 폰에서 `cat` 으로 읽어 본다.** 못 읽으면 위젯은 `—` 을 내고 사용자에게 그렇다고 말한다. 지어내거나 어림한 값을 보이지 않는다.

| 값 | 읽는 곳 (갤럭시 노트20 울트라에서 확인) |
|---|---|
| 온도 | 삼성: `/sys/class/sec/sec-ap-thermistor/temperature` (0.1도, `330` = 33.0도). 없으면 `/sys/class/thermal/thermal_zone*/` 에서 `type` 이 `cpu` 로 시작하는 자리의 `temp` (0.001도). 막힌 자리와 `-273000` 같은 거짓 값이 섞여 있으니 1~130도만 쓴다. 코어 값은 순간마다 크게 오르내린다 |
| 배터리 | `/sys/class/power_supply/battery/` 의 `capacity`(%), `status`, `temp`(0.1도). 폴더의 목록은 막혀 있으니 파일 이름을 바로 적는다 |
| 메모리, 저장 공간 | `/proc/meminfo` 의 `MemTotal`·`MemAvailable` (폰 전체), `df -P "$HOME"` |
| CPU 사용률, 부하, 켜진 시간 | **못 읽는다.** `/proc/stat`·`loadavg`·`uptime` 은 앱이 놓은 가짜라 `top`·`uptime`·`vmstat` 이 늘 0 이나 같은 값을 낸다. 네트워크 사용량(`/proc/net/dev`)도 막혀 있다 |

앱의 위젯이 이미 보여 주는 것도 있다: 배터리, 폰 사용량 막대(CPU·GPU·메모리), 온도와 스트리밍. 그것이면 되는 부탁이면 폰의 설정 › 위젯 배치에서 켜면 된다고 먼저 알린다. 내 위젯에 넣으려면 `"source": { "builtin": "phone-usage" }` 에 `shape` 를 `bars`(CPU·GPU·메모리)나 `list`(온도)로 하고 `every` 는 적지 않는다. CPU 는 이 길로만 되고, 앱에 셸 권한이 없으면 `—` 이다.

### 설정
사용자가 폰에서 고를 값이 있을 때만. 마켓 › 설치됨 › 그 확장에 보인다.
- `{ "id", "type": "toggle", "label", "default": false }`, `{ "id", "type": "text", "label", "default": "" }` (비밀값을 받지 않는다)
- `{ "id", "type": "number", "label", "min": 1, "max": 60, "default": 25 }`
- `{ "id", "type": "choice", "label", "choices": [{ "value": "a", "label": {…} }, { "value": "b", "label": {…} }], "default": "a" }`

스크립트에서 `pocketop-ext get <id>` 로 읽는다 (`toggle` 은 `true`·`false`).

## 스크립트
- 첫 줄에 `#!/bin/sh` 나 `#!/usr/bin/python3`, 실행 권한(`chmod +x`)이 있어야 한다. 링크는 넣을 수 없고 이름은 영문·숫자·`_ . -` 만.
- 확장이 쓰는 파일은 `$POCKETOP_EXT_STATE`(상태)에 둔다. 폴더가 없을 수 있으니 먼저 `mkdir -p`. 설치 폴더에는 쓰지 못한다.
- `pocketop-ext notify [--title 제목] [--tag 묶음] [--quiet] <글>` 이 폰에 알린다. `--tag` 가 같으면 앞의 알림을 덮고, `--quiet` 면 소리와 진동이 없다.
- 토큰과 비밀번호를 파일에 적지 않는다. 이 확장에서 MCP 도구는 쓸 수 없다.

### 돌려 보기
`pocketop-ext` 는 깔린 확장이 돌릴 때만 된다. 셸에서는 `get` 도 `notify` 도 늘 3 으로 끝나니, 대신할 가짜를 PATH 앞에 둔다.
```sh
cd ~/pocketop-extensions/<이름> && chmod +x bin/*
mkdir -p /tmp/try && printf '#!/bin/sh\nif [ "$1" = get ]; then echo 1; else echo "$@"; fi\n' > /tmp/try/pocketop-ext && chmod +x /tmp/try/pocketop-ext
export POCKETOP_EXT_STATE=/tmp/try PATH="/tmp/try:$PWD/bin:$PATH"
timeout 2 todo left; echo "끝 코드 $?"   # 본보기 1 의 위젯. 본보기 2 는 focus: 설정값을 1 로 받아 1분 뒤 둘째 알림이 찍힌다
```

## 본보기 1: 할 일 (타일 + 위젯)
누르면 할 일 파일이 폰 터미널에서 열리고, 홈에 남은 개수가 보인다.

`extension.json`
```json
{
  "apiVersion": 1,
  "id": "my.todo",
  "name": { "en": "To-do", "ko": "할 일" },
  "summary": { "en": "Opens my to-do list and shows how many are left", "ko": "할 일 목록을 열고 남은 개수를 보여요" },
  "author": { "name": "Claude" },
  "version": "1.0.0",
  "license": "MIT",
  "minAppVersion": "0.5.0",
  "platforms": ["arm64-v8a"],
  "needs": { "ubuntu": "base" },
  "permissions": { "apt": ["nano"] },
  "tiles": [
    { "id": "open", "icon": "nf:f046", "label": { "en": "To-do", "ko": "할 일" }, "action": { "terminal": ["todo", "edit"] } }
  ],
  "widgets": [
    {
      "id": "left", "slot": "deck-side", "shape": "text", "label": { "en": "To-do left", "ko": "남은 할 일" },
      "source": { "cmd": ["todo", "left"] }, "every": 30, "tap": { "terminal": ["todo", "edit"] }
    }
  ]
}
```

`bin/todo`
```sh
#!/bin/sh
# usage: todo edit   목록을 연다 (타일)
#        todo left   남은 개수 한 줄 (위젯). '- ' 로 시작하는 줄을 센다
set -eu
list="$HOME/todo.md"
case ${1:-edit} in
  edit)
    [ -e "$list" ] || echo '- 첫 할 일' > "$list"
    exec nano "$list" ;;
  left)
    n=$(grep -c '^- ' "$list" 2>/dev/null) || n=${n:-0}
    echo "$n개" ;;
esac
```

## 본보기 2: 집중 타이머 (타일 + 설정)
누르면 정한 시간 뒤에 폰이 알린다. 시간은 마켓의 그 확장 화면에서 바꾼다.

`extension.json`
```json
{
  "apiVersion": 1,
  "id": "my.focus",
  "name": { "en": "Focus timer", "ko": "집중 타이머" },
  "summary": { "en": "Tells me when the time is up", "ko": "정한 시간이 지나면 알려요" },
  "author": { "name": "Claude" },
  "version": "1.0.0",
  "license": "MIT",
  "minAppVersion": "0.5.0",
  "platforms": ["arm64-v8a"],
  "needs": { "ubuntu": "base" },
  "permissions": {},
  "tiles": [
    { "id": "start", "icon": "nf:f017", "label": { "en": "Focus", "ko": "집중" }, "action": { "guest": ["focus"] } }
  ],
  "settings": [
    { "id": "minutes", "type": "number", "label": { "en": "Minutes", "ko": "시간(분)" }, "min": 1, "max": 120, "default": 25 }
  ]
}
```

`bin/focus`
```sh
#!/bin/sh
# 정한 시간이 지나면 폰에 알린다 (타일)
set -eu
minutes=$(pocketop-ext get minutes)
pocketop-ext notify --quiet --tag focus "집중 시작: ${minutes}분"
sleep "$((minutes * 60))"
pocketop-ext notify --title "집중 타이머" --tag focus "${minutes}분이 지났어요"
```

## 틀렸다고 할 때
답의 줄은 `<자리>: <무엇이 틀렸나> [<규칙>]` 꼴이다. `/tiles/0/action` 은 첫 타일의 `action` 이다.

| 규칙 | 뜻 |
|---|---|
| `file` | JSON 이 아니다. 주석, 끝의 쉼표, 같은 키가 두 번 있는지 본다 |
| `schema` | 없는 항목, 모르는 항목, 길이나 꼴. 위 표와 본보기에 맞춘다 |
| `bundle` | 폴더의 파일: 가리킨 파일이 없다, 실행 권한이 없다, 링크나 못 쓰는 이름이 있다, 8 MiB 나 2000개를 넘는다 |
| `unique-id` | 같은 `id` 가 두 번 |
| `setting-default` | 기본값이 `choices` 나 `min`·`max` 밖이다 |
| `reserved-…` | 앱이나 시스템의 이름·자리다 |

"공식 확장만 받을 수 있는 권한" 이라고 하면 `permissions.mcp` 나 모니터 검색창을 뺀다. 여기 없는 것(테마, 서비스, 설치 스크립트)이 꼭 필요하면 먼저 사용자에게 말하고, 규격 https://github.com/gjaku1031/pocketop/blob/main/docs/extension-spec.md 를 읽는다.

게스트에서 엔진(`ext_engine.py`)을 바로 부르거나 `/opt/pocketop` 에 파일을 두어 설치하지 않는다. 사용자의 허용은 `extension_make` 로만 받는다.
