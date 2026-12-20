# 0022. 배포: GitHub Release, 시각으로 매기는 versionCode, 저장소 밖의 릴리스 키

- 상태: 채택 (2026-11-30). 채널, 빌드 종류, 안정판의 versionCode 는 [0039](0039-two-channels-release-builds.md) 가 고쳤다

## 결정
**업데이트**
- GitHub Release 로만 낸다. `targetSdk 28` 이라 Play 에는 올릴 수 없다.
- 채널의 최신은 versionCode 로 고른다. 안정판은 `releases/latest` 로 묻는다. 개발판이 쌓이면 마지막 안정판이 목록의 첫 쪽 밖으로 밀리기 때문이다.
- versionCode 는 2026-01-01 UTC 부터 지난 분이다 (`tools/ci/version-code.sh`). Actions 의 run number 는 워크플로나 저장소가 바뀌면 1 부터 다시 세서 덮어 깔 수 없게 된다.
- 업데이트는 인증 없이 공개 Release 를 묻는다. 비공개 동안 쓰던 토큰([0013](0013-update-token-pasted-on-phone.md))은 저장소를 공개하며 없앴다 (PRD 결정 132).

**서명**
- 릴리스 키는 저장소 밖에 둔다. CI 는 시크릿 `POCKETOP_RELEASE_*` 넷을 임시 파일로 풀어 쓰고 지운다. 시크릿이 없으면 안드로이드의 debug 키로 서명한다.
- 키가 바뀌면 이미 깔린 앱 위에 깔리지 않는다. 처음부터 새 키 하나로 모든 CI 빌드를 서명한다. 키를 잃으면 업데이트를 다시는 낼 수 없으니 두 곳 넘게 보관한다.
- fork PR 에는 시크릿이 가지 않는다. 그 빌드는 공식 앱 위에 깔리지 않는다.

**CI**
- 저장소가 비공개인 동안만 self-hosted runner 를 쓴다. 공개면 모든 잡이 GitHub-hosted 로 간다.
- **공개하기 전에 self-hosted runner 를 저장소에서 떼어 낸다.** fork PR 은 워크플로 파일을 고쳐 낼 수 있어서, 파일 안의 조건만으로는 남의 코드가 우리 기계에서 도는 것을 막지 못한다.
- 워크플로의 기본 권한은 읽기다. Release 를 올리는 잡만 쓰기를 갖는다.

## 버린 것
- 채널마다 다른 키: 오갈 때마다 다시 깔고 데이터를 잃는다.
- `pull_request_target`: 시크릿과 쓰기 권한이 있는 자리에서 fork 코드를 돌리게 된다.
