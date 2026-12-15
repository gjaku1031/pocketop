# Pocketop 확장

[English](README.md)

확장은 폴더 하나다. 무엇을 하는지 적은 `extension.json`(manifest)과 우분투 안에서 도는 스크립트가 든다. 안드로이드 코드는 넣을 수 없다.
여기서는 첫 확장을 만들어 공식 목록에 올리기까지를 다룬다. 항목 하나하나의 뜻은 [확장 규격](../docs/extension-spec.md)에 있다.

**지금 앱이 하는 일.** 마켓에서 확장을 깔고, 올리고, 지운다. `services` 와 `startup` 을 띄우고, `pocketop-ext` 에 답하고, 위젯을 폰 화면과 데스크탑의 막대와 바탕에 보인다 (설정 › 모양 › 위젯 배치). 타일은 홈에 붙고, 설정 항목은 마켓의 그 확장 화면과 `group` 을 적은 설정의 묶음에 보인다. 테마를 입히고 해제한다 (설정 › 모양 › 테마). `image` 항목은 확장의 후보나 폰의 갤러리에서 고르고, `pocketop` 을 적으면 그 그림이 폰 화면의 배경도, `desktop` 을 적으면 모니터의 배경도 된다 (예제 `sky` 가 둘을 함께 쓴다).

## 첫 확장

필요한 것: 이 저장소, Python 3, 리눅스. 폰에 깔 때는 공개 GitHub 저장소가 하나 있거나, adb 와 직접 빌드한 debug 앱이 있어야 한다.

**1. 예제를 복사한다.** [`examples/water`](examples/water) 는 타일과 위젯이 명령 하나를 함께 쓴다. 패키지도 설치 스크립트도 없다. 저장소 맨 위에서:

```bash
cp -r extensions/examples/water extensions/examples/tea
cd extensions/examples/tea
mv bin/water-example bin/tea
sed -i 's/water-example/tea/g' extension.json bin/tea
```

**2. 내 것으로 고친다.** `extension.json` 에서:

- `id`: `<GitHub 계정>.<이름>`, 소문자로 (`alice.tea`). 점 없는 id 는 공식 목록에서만 쓴다.
- `name`, `summary`, `description`, `author`, `license`
- 타일과 위젯의 `label` 과 `icon` (`nf:` 뒤에 [Nerd Font](https://www.nerdfonts.com/cheat-sheet) 코드)

라이선스 원문을 `LICENSE` 로 묶음에 넣는다. 공식 목록에 올리려면 있어야 한다.

`bin/tea` 는 평범한 실행 파일이다. 위젯의 명령은 값을 한 번 쓰고 2초 안에 끝나야 한다: 글 한 줄이나 JSON 하나 ([꼴](../docs/extension-spec.md#36-위젯-widgets)). 깔기 전에 컴퓨터에서 먼저 돌려 볼 수 있다. 엔진이 주는 상태 폴더만 대신 넣어 준다:

```bash
export POCKETOP_EXT_STATE=$(mktemp -d)
bin/tea add; bin/tea today
```

앱에 부탁하는 `pocketop-ext` 는 컴퓨터에 없어 "not found" 가 나온다. 폰에서는 된다.

**3. 검사한다.** 다시 저장소 맨 위에서:

```bash
tools/ci/ext-manifest-check.py extensions/examples/tea
tools/rootfs/ext-engine-test.sh -k installable_examples
```

앞의 것은 manifest 와 파일을 본다. 테마라면 앱이 바꿔 쓸 색과 흐린 색도 "참고" 로 알린다. 뒤의 것은 `extensions/examples/` 의 확장을 모두 버리는 우분투에 깔았다 지우고, 깔기 전과 달라진 것이 있으면 실패한다. 네트워크는 쓰지 않고 apt 패키지는 빈 것으로 대신하므로, 패키지의 프로그램이 정말 도는지는 폰에서 본다.

**4. 폰에 깐다.** 폰에는 우분투가 깔려 있고 화면 잠금이 있어야 한다. 길은 둘이다.

*GitHub 저장소로 (앱은 어느 판이나).* `tea` 폴더를 공개 저장소에 올린다. 저장소 주인의 이름이 `id` 의 앞부분과 같아야 한다. 폰의 설정 › 업데이트와 정보에서 개발자 옵션을 켜고 '저장소 주소로 확장 추가' 에 주소를 넣는다. 마켓의 커뮤니티 칸에 "확인 안 됨" 으로 나오면 골라서 설치한다.
태그가 없으면 기본 브랜치의 마지막 커밋을 쓰므로, 고친 것을 push 하고 주소를 다시 넣으면 판 번호가 같아도 '다시 설치' 로 바꿀 수 있다. `v1.0.0` 같은 태그가 있으면 가장 높은 태그를 쓴다.

*파일로.* [직접 빌드한 debug 앱](../CONTRIBUTING.md#빌드)에서:

```bash
tar -C extensions/examples -czf tea.tar.gz tea
adb push tea.tar.gz /sdcard/Download/
tools/debug/gui.sh ext 'install /sdcard/Download/tea.tar.gz' --wait 600
```

어느 길이든 폰에 뜬 확인창을 끝까지 내려 허용한다. 타일은 홈의 빈칸에 붙고, 위젯은 설정 › 모양 › 위젯 배치에 나온다. debug 앱에서는 이것도 된다:

```bash
tools/debug/gui.sh gui 'widget try bar 5 /opt/pocketop/bin/tea today'   # 깔지 않은 위젯 명령도 폰 화면에 끼워 본다. 'widget try off' 로 뺀다
tools/debug/gui.sh gui 'extension tile alice.tea/drink'   # 홈의 타일을 누른다. 'extension' 만 치면 타일과 설정을 모두 보인다
tools/debug/gui.sh ext 'remove alice.tea'
```

파일로 고쳐서 다시 깔 때는 `version` 을 올린다. 로그의 자리와 나머지 명령은 [디버그 글](../docs/DEBUGGING.md)의 "확장 깔아 보기" 에 있다.

## 예제

| 예제 | 보이는 것 |
|---|---|
| [`water`](examples/water) | 타일이 값을 바꾸고 위젯이 막대로 보인다. 위젯의 JSON 출력, 상태 폴더, 대상을 적은 알림 |
| [`hello`](examples/hello) | apt 패키지, 선언한 파일, 설치 스크립트, 켜질 때 도는 명령, 폰 터미널을 여는 타일, 데스크탑 막대에서 아이콘이 도는 위젯 |
| [`notes`](examples/notes) | 타일의 네 동작(화면 없이, 폰 터미널, 모니터, 앱에 든 기능)과 설정 항목. 설정값 읽기, `apply` |
| [`ssh`](examples/ssh) | 사람에게 묻기: 폰에서 비밀값 받기, 공유 시트, 남겨야 하는 데이터 |
| [`sky`](examples/sky) | 그림만 든 확장: 폰 화면과 모니터의 배경을 함께, 또는 모니터만 따로 고른다. 스크립트가 없고 우분투 없이도 된다 (그때는 폰 화면만) |
| [`paper`](examples/paper) | 테마: 폰의 색과 KDE 데스크탑의 색을 함께 바꾸고, 해제하면 되돌린다. 우분투가 없어도 폰 부분은 쓴다 |

깔 수는 없고 manifest 만 있는 예제는 [`schema/examples`](schema/examples) 에 더 있다.

## manifest

꼭 있어야 하는 항목은 `apiVersion`, `id`, `name`, `summary`, `author`, `version`, `license`, `minAppVersion`, `platforms`, `needs`, `permissions` 다. 나머지는 쓸 때만 적는다.

| 하고 싶은 일 | 적는 곳 |
|---|---|
| apt 패키지 깔기 | [`permissions.apt`](../docs/extension-spec.md#33-권한-permissions). 스크립트에서 `apt install` 하지 않는다 |
| 제 폴더 밖에 파일 쓰기 | [`permissions.files`](../docs/extension-spec.md#33-권한-permissions) 와 `install` |
| 홈에 타일 | [`tiles`](../docs/extension-spec.md#35-타일-tiles) |
| 사람이 고르는 값 | [`settings`](../docs/extension-spec.md#38-설정-항목-settings). 스크립트는 `$POCKETOP_EXT_CONFIG/settings.json` 에서 읽는다 |
| 폰과 데스크탑의 색·배경 | [`themes`](../docs/extension-spec.md#37-테마-themes) |
| 값 보이기 | [`widgets`](../docs/extension-spec.md#36-위젯-widgets) |
| 프로그램을 띄워 두기, 켜질 때 한 번 돌리기 | [`services`, `startup`](../docs/extension-spec.md#39-자동-실행-services-startup) |
| 사용자의 셸에 명령 내놓기 | [`commands`](../docs/extension-spec.md#310-스크립트명령자산데이터) |
| 8 MiB 를 넘는 파일 | [`assets`](../docs/extension-spec.md#310-스크립트명령자산데이터) |
| 사람에게 묻고 알리기 | [`pocketop-ext`](../docs/extension-spec.md#43-앱에-부탁하기-pocketop-ext) |

편집기에 [스키마](schema/extension-v1.schema.json)를 걸면 항목이 자동으로 완성된다. 예제의 `$schema` 는 이 저장소 안의 상대 경로라, 폴더를 내 저장소로 옮기면 `https://github.com/gjaku1031/pocketop/raw/main/extensions/schema/extension-v1.schema.json` 으로 바꾸거나 지운다. 앱은 이 값을 읽지 않는다. 명령은 셸을 거치지 않는다: `["sh", "-c", "…"]` 로 적지 않으면 `~` 와 `&&` 는 풀리지 않는다.

전역 단축키는 되도록 기본으로 쥐지 않는다. 앱을 여는 키처럼 사람마다 다른 것은 비워 두고 설정에서 고르게 하고, 꼭 쥐어야 하는 것은 `description` 에 적는다 ([심사 기준 C5](REVIEW.ko.md#c-필요한-만큼만)).

## 알림 보내기

확장이 띄운 프로그램에서 한 줄이면 폰의 알림, 모니터 구석의 알림, 소리와 진동이 된다. 무엇의 알림인지 `--target` 에 적으면 사람이 그것만 끌 수 있다 (Pocketop 0.5.1 부터).

```sh
#!/bin/sh
# 밤마다 도는 백업의 알림. 사람은 '사진' 만 끄고 '문서' 는 받을 수 있다
for what in 사진 문서; do
  if backup "$what"; then
    pocketop-ext notify --target "$what" --title "$what" --quiet "백업했어요" || true
  else
    pocketop-ext notify --target "$what" --title "$what" "백업하지 못했어요" || true
  fi
done
```

- 사람은 우분투의 Claude 에게 "사진 백업 알림 꺼 줘" 라고 시킨다. Claude 는 `--target` 의 글을 보고 고르고, 사람은 설정에서 그 글을 다시 본다. 늘 같은 글로 적고 번호나 시각을 넣지 않는다.
- 알림은 실패할 수 있다: 사람이 껐거나 너무 잦다. `|| true` 로 하던 일을 이어 간다.
- 사람의 셸이나 `cron` 에서 바로 부르면 앱이 받지 않는다. `services` 에서 부르거나 `commands` 로 내놓은 명령을 부른다.
- 한 대상에서 여러 가지를 알리면 `--tag` 로 줄을 나눈다. 나머지는 [규격](../docs/extension-spec.md#43-앱에-부탁하기-pocketop-ext)에 있다.

본보기는 [`water`](examples/water) 다: 한 잔마다 오는 알림과 목표를 채운 알림을 따로 끈다. 다른 도구가 낸 알림을 옮길 때도 같다: 서비스가 그 알림이 어디서 왔는지(서버의 패널 하나, 작업 하나) 찾아 그것을 대상으로 적어 보낸다. 앱은 그 도구를 모른다.

## 깨끗이 지워지게

엔진은 **선언한 것**을 깔기 전으로 되돌린다. 그래서 대부분의 확장에는 `uninstall` 이 필요 없다.

- 새로 만드는 파일은 `own`, 이미 있을 수 있는 파일에 몇 줄을 더하면 `block`, 통째로 바꾸면 `restore` 로 선언한다 ([방식](../docs/extension-spec.md#33-권한-permissions)).
- 확장을 지워도 일부러 남기는 홈의 파일(사람이 받겠다고 한 프로그램, 이어서 고쳐 쓰는 설정)은 `keep` 으로 선언한다. 확인창에 "확장을 지워도 남아요" 로 보이고, 엔진은 되돌리지도 지우지도 않는다. 저절로 도는 자리와 `~/.ssh` 같은 [위험한 자리](schema/examples/keep-never.json)에는 쓸 수 없다. 까닭을 `description` 에 적고 `minAppVersion` 을 `0.4.0` 이상으로 한다.
- 확장의 값은 `$POCKETOP_EXT_CONFIG` 와 `$POCKETOP_EXT_STATE` 에 둔다. 사람이 '같이 지우기' 를 고를 때 엔진이 지운다.
- 그 밖에 사람이 잃으면 안 되는 것(만든 키, 세이브)은 `data` 로 선언한다.
- `install` 은 여러 번 돌아도 되게 쓴다. 업데이트와 다시 깔기에도 불린다.
- 설치 폴더의 경로를 파일에 적지 않는다. 판마다 다르다. `/opt/pocketop/bin/<명령>` 이나 `$POCKETOP_EXT_DIR` 을 쓴다.

## 공식 목록에 올리기

공식 목록은 이 폴더의 [`index.json`](index.json) 이다. 확장은 내 GitHub 저장소에 그대로 있고, 목록에는 **심사한 커밋과 그 묶음의 해시**만 적는다.

1. [심사 기준](REVIEW.ko.md)을 읽는다. 라이선스는 오픈소스여야 한다.
2. 확장을 공개 저장소에 올리고 커밋한다. 묶음은 저장소 맨 위나 세 단계 안의 폴더다.
3. 추적하지 않는 파일이 없는 작업 폴더에서 해시를 낸다: `tools/ci/ext-manifest-check.py --digest <묶음 폴더>`
4. `index.json` 의 `extensions` 에 더한다. `path` 는 묶음이 저장소 맨 위에 있으면 뺀다. 설치 가이드에서 권할지를 정하는 `recommended` 는 적지 않는다: 심사하는 사람이 정한다.

   ```json
   {
     "id": "alice.tea",
     "repository": "https://github.com/alice/pocketop-tea",
     "path": "extensions/tea",
     "version": "1.0.0",
     "commit": "<커밋 40자>",
     "sha256": "<3 에서 낸 해시>"
   }
   ```

5. 커밋하고 `tools/ci/ext-index.py check --base origin/main` 을 돌린다. CI 도 같은 것을 본다.
6. PR 을 연다 ([커밋과 PR 의 규칙](../CONTRIBUTING.md#커밋과-pr)). 본문에 무엇을 하는 확장인지, 권한마다 왜 필요한지, 폰에서 본 것을 적는다.

새 판도 같은 길이다: `version`·`commit`·`sha256` 을 고친 PR 을 연다. 저장소나 id 가 바뀌거나 여럿을 하나로 합치면 `replaces` 를 쓴다 ([목록의 항목](../docs/extension-spec.md#목록)). 새 확장의 판은 옛것들보다 높게 하고, 옛것이 해 둔 일을 `install` 이 알아보게 짠다: 깔린 옛것은 엔진이 이어받아 그 파일과 설정을 넘겨준다 ([규격 3.1 "id"](../docs/extension-spec.md#31-맨-위-항목), 본보기는 `starter` 가 맥 스타일 스타터·상단바 칩·런처·위젯 묶음을 이은 것이다).
