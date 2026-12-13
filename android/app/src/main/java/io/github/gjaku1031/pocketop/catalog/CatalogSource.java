package io.github.gjaku1031.pocketop.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

/**
 * 목록과 묶음이 오는 곳. 운영은 {@link GitHubCatalog}, 시험은 가짜. 모두 망을 쓰므로 뒷 스레드에서 부른다.
 * 여기서 온 것은 무엇이든 믿지 않는다: 목록은 {@link Catalog} 가, 묶음은 설치 쪽(extension/Offer)이 확인한다.
 */
interface CatalogSource {
    /** 지금 올라와 있는 목록의 커밋. 파일 셋을 한 시점의 것으로 받고, 바뀐 것이 없으면 받지 않으려고 먼저 묻는다 */
    String head() throws IOException;

    /** 그 커밋에 있는 목록 파일. 없으면 null */
    byte[] file(String commit, String name) throws IOException;

    /** 남의 저장소의 태그 → 커밋. 하나도 없으면 빈 것이다 */
    Map<String, String> tags(Repository repository) throws IOException;

    /** 그 저장소의 기본 브랜치의 끝 커밋 */
    String tip(Repository repository) throws IOException;

    /** 저장소의 그 커밋 전체 (tar.gz). 부르는 쪽이 닫는다 */
    InputStream archive(Repository repository, String commit) throws IOException;
}
