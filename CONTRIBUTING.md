# 기여하기

*This guide is in Korean. Issues in English are welcome.*

코드를 어떻게 쓰는지는 [CODING_STANDARDS.md](CODING_STANDARDS.md), 무엇을 만드는지는 [기획서](docs/PRD.md) 에 있다.

## 빌드

필요한 것: JDK 21, Android SDK (platform 37, build-tools 37.0.0, NDK 27.1.12297006, CMake 3.31.6), `perl`·`make`·`curl`. `ANDROID_HOME` 을 정하거나 `android/local.properties` 에 적는다. 안드로이드의 공식 빌드 도구는 x64 에서만 돈다.

```bash
vm/kit.sh build                               # 가상 머신에 드는 것 (docker 와 Go 가 있는 arm64 리눅스)
cp -R vm/out/assets vm/out/jniLibs android/app/src/avf/
cd android && ./gradlew assembleAvfDebug      # app/build/outputs/apk/avf/debug/app-avf-debug.apk
```

- 처음 빌드할 때 OpenSSL 의 소스(51 MB)를 받아 짓느라 몇 분이 더 걸린다. 이미 받은 파일이 있으면 `OPENSSL_TARBALL` 로 준다.
- 가상 머신에 드는 것(커널, 모듈, 렌더러, initrd)을 먼저 짓지 않으면 그 APK 로는 우분투가 켜지지 않는다. 짓는 법과 시험은 [vm/README.md](vm/README.md). 앱에 담는 adb 는 `tools/adb-build` 가 짓는다.
- 밖에 내는 것은 release 종류다. debug 와 다르게 도는 것이 있으면 `./gradlew assembleAvfRelease` 로도 본다 ([ADR-0039](docs/adr/0039-two-channels-release-builds.md)).
- 직접 빌드한 APK 는 그 기계의 debug 키로 서명된다. 공식 빌드 위에 덮어 깔리지 않으니 먼저 지워야 하고, 지우면 우분투 데이터도 사라진다.

## 시험

```bash
tools/dev/unit-test.sh                        # 단위 시험 전체
tools/dev/unit-test.sh --tests '*KeyRoute*'   # 일부만
cd android && ./gradlew lintAvfDebug          # lint-baseline.xml 밖의 경고가 있으면 실패
```

셸·파이썬·네이티브 검사의 명령은 [build.yml](.github/workflows/build.yml) 에 있는 그대로 돌리면 된다.

## 커밋과 PR

1. 이슈를 먼저 만든다. 브랜치는 main 에서(가상 머신의 판을 모으는 동안은 `avf` 에서) `<이슈 번호>-<짧은-영문-설명>` 으로 딴다. 긴 브랜치(dev, hotfix)는 두지 않는다.
2. 커밋 제목은 한국어 한 줄로 무엇을 바꿨는지 쓰고, 끝에 이슈 번호를 단다. 본문에는 까닭을 쓴다.
3. **모든 커밋에 서명한다**: `git commit -s`. [DCO](https://developercertificate.org/) 에 동의한다는 뜻이다. 빠뜨렸으면 `git rebase --signoff origin/main`.
4. `Co-Authored-By` 같은 도구 꼬리말은 붙이지 않는다.
5. PR 은 [양식](.github/pull_request_template.md) 을 채운다. 코드를 고쳤으면 **어울림** 석 줄을 적는다 (기준: [임시방편](CODING_STANDARDS.md#임시방편)).
   - 까닭과 주인: 왜 그랬고, 그 일을 맡은 코드가 어디인지
   - 다른 길: 무엇이 더 있었고 왜 이것을 골랐는지
   - 남은 임시방편: 없앨 조건과 이슈. 없으면 "없음"

**개인 정보를 올리지 않는다.** 로그와 스크린샷의 주소, 계정, 기계 이름을 먼저 지운다. 예시에는 `192.0.2.x` 와 `example.com` 을 쓴다.
`git config core.hooksPath tools/git-hooks` 를 하면 커밋과 push 때 검사한다. 이 훅은 `~/.config/pocketop/privacy-values.txt`(권한 600, 한 줄에 하나)에 적어 둔 내 이름과 기계 이름도 찾고, 목록이 없으면 커밋을 막는다.

남의 코드나 글꼴, 아이콘, 소리를 들이면 [docs/third-party.md](docs/third-party.md) 와 [NOTICE](NOTICE) 를 같이 고친다. GPL-3.0 과 맞지 않는 것은 넣을 수 없다.

## 머지 조건

- CI 가 통과한다. 문서만 바꾼 PR 은 DCO·개인 정보 검사와 가벼운 문서 검사(기능·명령 목록, 옛 이름, `docs.yml`)만 돈다.
  CI 는 두 층이다 ([build 워크플로](.github/workflows/build.yml) 머리). **PR** 은 빠른 층(5분 안팎)이라 Java 컴파일·단위 시험·lint·셸과 글 검사만 하고, 네이티브(C/JNI·CMake·gradle)를 고친 PR 만 네이티브도 컴파일한다. APK 를 묶지 않으므로 PR 에는 폰에 깔 APK 가 없다. **손 실행과 main** 이 가상 머신의 것을 짓고 APK 를 묶는다. `vm/` 을 고치면 그 폴더의 워크플로(`vm-….yml`)가 따로 돈다.
  한 PR 만 느린 층으로 보려면 그 브랜치에 손 실행을 건다: `tools/gh workflow run build.yml --ref <브랜치>`. 결과는 그 커밋의 검사로 PR 에 붙고, 폰에 깔 아티팩트도 거기서 나온다.
- 화면·GPU·입력·소리를 바꾸면 **폰에서 확인한 것**을 PR 에 적는다: 기기, 안드로이드 판, 잰 값이나 본 것. 확인하지 못했으면 못 했다고 적는다.
- 되돌리기 어려운 것은 메인테이너가 먼저 동의해야 한다.
  - 서명 키, `applicationId`, `targetSdk`
  - 우분투의 디스크(`files/vm`)의 꼴, 백업 형식, 옛 판의 백업을 읽는 길
- 되돌리기 비싼 결정을 새로 하면 [ADR](docs/adr/README.md) 을 더한다. 기기 때문에 생긴 문제를 풀었으면 [FINDINGS](docs/FINDINGS.md) 에 적는다.
- squash 로 머지한다.
