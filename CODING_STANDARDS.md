# 코딩 기준

사람이 판단해야 하는 규칙만 적는다. 기계로 잡을 수 있는 것은 검사로 만든다 (`tools/ci/`, lint).
아래의 Java 이름은 `io.github.gjaku1031.pocketop` 아래의 것이다.

## 이름과 말

- 이름은 [용어집](GLOSSARY.md) 의 낱말을 쓴다. 주석·로그·문서는 한국어, 식별자와 명령은 원문이다.
- 주석에는 **왜**를 쓴다. 기기나 안드로이드의 제약 때문에 이상해 보이는 코드에는 까닭과 `F-번호`([FINDINGS](docs/FINDINGS.md)) 또는 `ADR-번호`([ADR](docs/adr/README.md))를 단다.

## 구조와 주석 (0.6.0, [ADR-0072](docs/adr/0072-screen-command-feature-and-comments.md))

- **모든 기능은 명령으로 닿는다** ([ADR-0070](docs/adr/0070-command-line-and-grades.md)). 기능을 더하거나 바꾸면 명령과 그 등급, `docs/FEATURES.md` 의 줄을 같이 고친다.
- **한 방향**: 조립 → 화면 → 명령 → 기능 → 기반. 아래는 위를 모른다(`PocketopApp` 으로 캐스트하지 않는다). 패키지는 기능별로 나눈다. 패키지마다의 층은 [docs/layers.md](docs/layers.md) 의 표, 검사는 `tools/ci/layer-check.py`.
- **설정 페이지가 값을 바꾸는 길은 명령을 지난다.** 다른 화면까지 모두 명령으로 지나게 하는 것은 하지 않는다 (ADR-0072 결정 2: 누르는 것에 묻는 창이 생겨 동작이 바뀐다). 그런 화면은 명령과 같은 기능 코드를 부른다. 읽기는 기능에서 바로 한다.
- **Java 의 public·protected 메서드와 타입에는 Javadoc.** 첫 문장은 무엇, 다음은 왜. 인자가 있으면 `@param`, 돌려주면 `@return` 에 뜻·단위·허용 값을 적는다(`@param key 키` 같은 뻔한 말은 쓰지 않는다). 상류에서 가져온 파일은 뺀다. 네이티브 C 는 읽을 만하게 주석을 단다.
  빠진 Javadoc·`@param`·`@return` 은 `tools/ci/javadoc-check.py` 가 막는다. `@Override` 와 `{@inheritDoc}` 는 상위의 글을 따르니 다시 쓰지 않는다.
- **이전 저장소의 `#번호` 는 쓰지 않는다.** 있던 자리는 까닭 한 문장으로 바꾸고 번호를 지운다. `F-`·`ADR-`·`결정 N` 은 남긴다.
  Java 주석은 같은 검사가 본다. 지나가는 것은 `TODO(#번호)` 와 상류 이름을 앞에 둔 번호(`DroidDeck #4013`).

본보기:

```java
/**
 * 마우스 속도를 바꾼다. 화면과 명령줄이 이 명령 하나를 부르므로 값의 범위는 여기서만 정한다.
 *
 * @param step 바꿀 칸 수. 음수면 느리게, 범위는 -3 ~ 3
 * @return 바꾼 뒤의 속도 (1 ~ 10)
 */
public int changeMouseSpeed(int step) {
```

## 경계

**이름을 바꾸지 않는 것**
- 진입점 `PocketopActivity`, `PocketopApp`, `PocketopService`, `AutoStartReceiver`, `WatchdogJob`, `gui.GuiService`. 매니페스트와 예약된 작업, 바로가기가 이름으로 찾는다.
- `vt` 패키지와 `com.limelight`. JNI 함수 이름에 묶여 있다.

**상류 코드**
- 가져온 파일은 바꾼 줄만 바꾼다. 경고 정리, 줄 끝, 이름 바꾸기를 하지 않는다. 고친 자리에는 `Pocketop:` 주석을 단다.
- 처음 고치는 파일은 첫머리에 "Pocketop 이 고친 파일" 을 적는다. 스트리밍 모듈은 [UPSTREAM.md](android/moonlight/UPSTREAM.md) 의 목록도 고친다.
- 우리 동작은 상류 파일이 아니라 우리 패키지에 쓴다.

**프로세스**
- `:vm`, `:gpu`, `:files`, `:video` 에서 `Session.get` 처럼 프로세스마다 하나인 객체를 부르지 않는다. 빈 객체가 새로 생긴다. 메인의 상태는 Binder 로 넘긴다.

**게스트**
- 게스트에서 도는 스크립트는 저장소의 파일이 원본이다 (`vm/system/payload`, `vm/session/*/payload`, `vm/` 의 링크가 가리키는 것은 `guest/`). Java 문자열이나 heredoc 으로 넣지 않는다. shellcheck 가 보지 못한다.
- 우리 것은 커널과 initrd 로 켤 때마다 새로 놓인다. 디스크에 남는 것을 새로 만들면 앱을 되돌려도 남으니 [디스크의 꼴](docs/avf/DESIGN.md#디스크)을 먼저 본다.
- 우분투의 파일을 Java 로 나열하거나 지우지 않는다. 게스트에 시킨다. UTF-8 이 아닌 파일 이름에서 프로세스가 죽는다 ([F-30](docs/FINDINGS.md#f-30)).

**스트리밍**
- 언제 붙고 끊는지는 `MoonlightStream`, 기기와 상류 코드를 부르는 일은 `AndroidStreamEngine` 에 둔다. 앞의 것은 안드로이드 클래스를 쓰지 않아 단위 시험이 돈다.

**폰 전체에 하나뿐인 이름**
- 셸 폴더(`/data/local/tmp`)의 파일과 abstract 소켓은 앱마다 나뉘지 않는다. 이름을 `pocketop-avf-` 로 시작한다. 옛 판이 `pocketop-` 으로 시작하는 이름을 쓰고, 한 폰에 둘이 같이 깔릴 수 있다 ([설계](docs/avf/DESIGN.md#옛-판과-한-폰에-깔렸을-때)). 시험은 `PhoneWideNamesTest`.

**바깥에서 온 것**
- 상한 때문에 입력을 잘랐으면 처리한 데까지만 기준점을 옮기고, 남은 수를 로그에 적는다.
- `/tmp` 처럼 여럿이 쓰는 곳의 폴더는 링크가 아니고 내 것인지 확인한 뒤 0700 으로 쓴다.

## 사용자에게 보이는 글

- Java 에 박지 않는다. `res/values/strings.xml`(영어)과 `res/values-ko/strings.xml`(한국어)에 같은 이름으로 넣고 `Texts.get(R.string.이름)` 으로 꺼낸다. 로그는 한국어 그대로. 검사: `tools/ci/hangul-check.py`.
- 말투와 용어는 [docs/WRITING.md](docs/WRITING.md). `tools/ci/writing-check.py` 가 말투와 조사를 보고, 장황한지는 리뷰에서 본다.
- 예외 원문이나 도구의 stderr 를 화면에 내지 않는다. `FailureText.of` 로 무엇이 안 됐고 무엇을 하면 되는지 쓴다. 원문은 로그에 남긴다.

**터미널 글은 영어만** (PRD 결정 128). `pocketop` 명령의 답·도움말·오류와 게스트 스크립트가 터미널에 찍는 글은 언어 설정과 상관없이 영어다. 폰 화면의 글(허용 창·비밀값 창·알림·홈, 설치 단계)은 폰의 언어다. 가름은 "터미널에 찍히는가".
- 명령의 답은 화면 밖 입구(`command/Exchange`)가 `Texts.inTerminal` 안에서 만든다. 그 안에서 폰 화면에 띄울 글(허용 창·`Call.secret` 창·알림)은 `Texts.onPhone` 으로 감싼다. 명령 몸통에서 새 폰 화면 글을 만들면 리뷰에서 이것을 본다.
- 터미널 모드는 스레드마다라 메인 스레드·일꾼으로 넘기면 따라가지 않는다. 답 글을 메인 스레드에서 엮으면 `onMainText`(= `Texts.carry`), 화면을 바꾸는 일은 `onMain`(폰의 언어)이다. 화면 일의 안 된 까닭은 글 대신 글을 만드는 것(Supplier)으로 돌려 부른 스레드에서 꺼낸다.
- 오래 쥐는 글(실패 까닭, 예약한 일 `Jobs` 의 제목·진행·끝)은 글이 아니라 `ShownText`·Supplier 로 쥐어 두 언어로 남긴다.
- 우분투에 담기는 스크립트(`guest/`, `vm/system`, `vm/session`)의 글은 `t "한국어" "English"` 로 둘 다 준다. 터미널에만 찍는 스크립트는 늘 영어를 낸다. 우분투의 설치(`pocketop-install`)는 글이 아니라 걸음과 까닭의 이름을 보내고, 앱이 폰의 언어와 영어로 말한다. 검사: `tools/ci/guest-hangul-check.py`.
- 시험 `TerminalAnswersTest` 가 모든 명령을 화면 밖 입구로 불러 한글이 섞이면 실패한다.

## 임시방편

증상만 막는 덧댐은 쌓일수록 고치기 어렵다.

**고치는 사람은**

- 고치기 전에 까닭을 잰 값이나 재현으로 확인한다. 까닭을 모른 채 막았으면 "고쳤다" 가 아니라 "막아 뒀다" 라고 적는다.
- 그 상태나 일을 이미 맡은 클래스나 스크립트(**주인**)에서 고친다. 플래그, 타이머, 예외, 재시도, 둘째 길을 더하기 전에 주인을 고치면 필요 없어지는지 본다.
- 같은 자리를 세 번째 고치게 되면(`git log -- <파일>`) 멈추고 구조를 본다. 지금 일보다 크면 이슈로 나눈다.
- 새 숫자(한도, 기다림, 되풀이)에는 잰 값과 까닭을 적는다. 이미 있는 숫자와 얽히면 그 관계를 한곳에서 정한다.
- 이 고침으로 필요 없어진 옛 고침, 설정, 기록은 같은 PR 에서 지운다.
- 급하면 막아 두어도 된다. 그 자리에 까닭과 없앨 조건, `TODO(#이슈)` 를 남긴다.

PR 에는 이것을 [어울림 석 줄](CONTRIBUTING.md#커밋과-pr)로 적는다.

**리뷰에서는** 바뀐 줄만 보지 않고 그 일을 맡은 코드와 함께 읽으며 아래를 찾는다.

1. 증상만 가리는 조건문, 플래그, 상태 기억
2. 같은 일을 하는 길이 둘로 갈라진 분기
3. 까닭 없는 숫자, 기다림이나 재시도로 때우기
4. 일반 규칙에 덧댄 예외, 있는 추상을 돌아간 길
5. 제품 경로에 남은 실험 스위치와 디버그 로그
6. 시험이 지키지 않는 특수 처리

찾은 것은 셋으로 나눈다.

| 분류 | 할 일 |
|---|---|
| 근본 해법이 있다 | 이 PR 에서 고친다. 못 하면 까닭과 `TODO(#이슈)` 를 달고 이슈를 연다 |
| 기기·플랫폼·상류의 제약이다 | 까닭을 주석으로 남기고 [막아 둔 것의 장부](docs/UPSTREAM.md)에 없앨 조건과 함께 적는다 |
| 아직 모른다 | 무엇을 알면 가를 수 있는지 이슈에 적는다 |

번호 없는 `TODO`·`FIXME`·`HACK`·`XXX` 는 CI 가 막는다. `python3 tools/ci/stopgap-check.py --diff origin/main` 이 더한 줄에서 후보를 찾아 준다.

## 리뷰에서 꼭 짚을 것

- 서명 키, `applicationId`, `targetSdk`, 게스트 데이터 구조, 백업 형식 ([머지 조건](CONTRIBUTING.md#머지-조건))
- 화면과 GPU 통로의 값(모듈 인자, `vblank_lead_us` 등), 가상 머신의 메모리 한도: 앞뒤로 잰 값이 있어야 한다 ([재는 법](docs/DEBUGGING.md#끊김과-지연-재기))
- 토큰, 키, 비밀번호가 코드·로그·assets 에 들어갔는지
- 이전 이름(`deck`)을 새로 쓰지 않는다. CI 의 `tools/ci/deck-check.py` 가 막고, 남겨야 하면 까닭과 함께 `tools/ci/deck-allow.txt` 에 적는다 (#201).
  같은 검사가 이름 바꾸기의 흉터(`pocketop#N`, 한 이름이 두 번 겹친 낱말)와 15바이트를 넘는 스레드 이름도 막는다.
- `filesDir` 에 새로 둔 데이터를 옮겨야 하면 `backup/BackupEntries` 의 목록에 넣었는지 ([ADR-0023](docs/adr/0023-pocketop-backup-encrypted.md))
