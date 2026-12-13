package io.github.gjaku1031.pocketop.catalog;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 목록이나 묶음을 쓰지 못하는 까닭. 글은 사용자 말이라 화면에 그대로 보인다 (FailureText). 자세한 것은 cause 로 로그에만.
 * 망이 없거나 끊긴 것은 여기 없다: 그 예외가 그대로 올라오고 FailureText 가 안다.
 */
public final class CatalogFailure extends ShownFailure {
    public enum Reason {
        /** 저장소가 비공개인 동안만: 토큰이 없거나 맞지 않는다 (ADR-0013) */
        TOKEN(R.string.catalog_token),
        RATE_LIMITED(R.string.catalog_rate_limited),
        SERVER(R.string.catalog_server),
        /** 아직 올라온 목록이 없다 */
        NOT_PUBLISHED(R.string.catalog_not_published),
        /** 서명이 없거나, 앱이 아는 키의 것이 아니거나, 내용과 맞지 않는다 */
        SIGNATURE(R.string.catalog_signature),
        /** 서명은 맞지만 이미 본 것보다 먼저 서명된 목록이다 */
        ROLLED_BACK(R.string.catalog_rolled_back),
        /** 이 앱이 모르는 꼴 */
        FORMAT(R.string.catalog_format),
        /** 목록이 가리키는 커밋을 받을 수 없다 */
        GONE(R.string.catalog_gone),
        /** 사람이 넣은 주소에 볼 수 있는 저장소가 없다 */
        NO_REPOSITORY(R.string.catalog_no_repository),
        /** 받은 묶음이 목록의 그것이 아니다: 해시나, 해시는 맞아도 id·판이 다르다 */
        MISMATCH(R.string.catalog_mismatch);

        private final int text;
        Reason(int text) { this.text = text; }
    }

    public final Reason reason;

    /** @param detail 로그에 남길 자세한 것 (사람에게는 보이지 않는다) */
    CatalogFailure(Reason reason, String detail) { this(reason, detail, null); }

    CatalogFailure(Reason reason, String detail, Throwable cause) {
        super(Texts.get(reason.text), new Exception(detail, cause));
        this.reason = reason;
    }
}
