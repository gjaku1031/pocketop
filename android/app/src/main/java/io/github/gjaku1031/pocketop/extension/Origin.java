package io.github.gjaku1031.pocketop.extension;

/**
 * 묶음이 온 곳 (출처, 규격 3.1).
 *
 * @param owner      {@link Kind#REPOSITORY} 일 때 저장소의 소유자. 그 밖에는 null
 * @param repository 저장소의 주소. 공식 목록의 것이면 목록에 적힌 저장소이고 모르면 null, 파일이면 null
 */
public record Origin(Kind kind, String owner, String repository) {
    enum Kind {
        /** 서명된 공식 목록 */
        OFFICIAL,
        /** 목록 밖의 저장소: 커뮤니티 칸, 개발자 옵션의 URL 추가 */
        REPOSITORY,
        /** 디버그 명령으로 넣은 파일. 디버그 빌드에만 있는 길이다 */
        FILE
    }

    static final Origin OFFICIAL = official(null), FILE = new Origin(Kind.FILE, null, null);

    static Origin official(String repository) { return new Origin(Kind.OFFICIAL, null, repository); }
    static Origin repository(String owner, String url) { return new Origin(Kind.REPOSITORY, owner, url); }

    /** 엔진의 기록에 남는 글 (ext_engine.py 의 --origin) */
    String text() { return kind == Kind.OFFICIAL ? "official" : kind == Kind.FILE ? "file" : repository; }

    /**
     * 깔린 확장을 이 출처의 같은 id 가 이어도 되나. 목록 밖에서 깐 것이 같은 저장소 그대로 공식 목록에 오른 때만 출처가 바뀐다 (결정 85).
     *
     * @param installed 깔린 확장의 기록에 있는 {@link #text}
     */
    boolean continues(String installed) { return text().equalsIgnoreCase(installed) || kind == Kind.OFFICIAL && installed.equalsIgnoreCase(repository); }

    /** 여기서 온 확장이 의존으로 데려와도 되는 출처인가 (규격 3.4 "어디서 찾나"). 확인하지 않은 저장소가 다른 확인하지 않은 저장소를 끌어오지 못하게 */
    boolean mayBring(Origin other) { return other.kind == Kind.OFFICIAL || other.text().equalsIgnoreCase(text()); }
}
