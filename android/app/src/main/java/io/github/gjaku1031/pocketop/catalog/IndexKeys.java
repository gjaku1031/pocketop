package io.github.gjaku1031.pocketop.catalog;

import java.util.List;

/**
 * 공식 목록의 서명을 확인하는 공개키 (결정: 기술 2·4차, docs/adr/0042). 비밀키는 저장소의 Actions secret 과 오프라인 백업에만 있다.
 * 비어 있으면 어떤 공식 목록도 받아들이지 않는다: 확인하지 않고 쓰는 길은 없다.
 * <p>
 * 키를 바꿀 때: 새 키를 여기에 더한 앱이 널리 깔린 뒤에 CI 가 새 키로 서명하게 하고, 그다음 판에서 옛 키를 뺀다.
 * 그래서 목록이다. 이 파일은 tools/ci/ext-publish.sh 도 읽는다: 서명한 것이 이 키로 확인될 때만 올린다 ("RW" 로 시작하는 글자열을 찾는다).
 */
final class IndexKeys {
    private IndexKeys() { }

    /** minisign 공개키의 둘째 줄 (base64) */
    static final List<String> OFFICIAL = List.of("RWRyzTSpEGSzXGQYeag1pCh0FskUAKVVB2imOdYKYdvcod144YUBXSet");
}
