package io.github.gjaku1031.pocketop.extension;

/**
 * 묶음이 온 곳 (출처, 규격 3.1).
 *
 * @param owner {@link Kind#REPOSITORY} 일 때 저장소의 소유자. 그 밖에는 null
 */
public record Origin(Kind kind, String owner) {
    enum Kind {
        /** 서명된 공식 목록 */
        OFFICIAL,
        /** 목록 밖의 저장소: 커뮤니티 칸, 개발자 옵션의 URL 추가 */
        REPOSITORY,
        /** 디버그 명령으로 넣은 파일. 디버그 빌드에만 있는 길이다 */
        FILE
    }

    static final Origin OFFICIAL = new Origin(Kind.OFFICIAL, null), FILE = new Origin(Kind.FILE, null);

    static Origin repository(String owner) { return new Origin(Kind.REPOSITORY, owner); }
}
