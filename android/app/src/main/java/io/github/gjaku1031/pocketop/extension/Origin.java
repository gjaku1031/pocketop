package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.Repository;

/**
 * 묶음이 온 곳 (출처, 규격 3.1). 패키지 밖에서는 만들 수도 볼 수도 없다. 앱에서 이것을 얻는 길은 {@link Offer} 의 둘이다: 받은 것이 목록이 말한 그 묶음일 때({@link Offer#receive}), 남겨 둔 것이 장부에 적힌 그 묶음일 때({@link Offer#kept}).
 *
 * @param repository 확장의 저장소. 파일이거나, 공식인데 장부에서 읽은 것이면 null
 */
record Origin(Kind kind, Repository repository) {
    enum Kind {
        /** 서명된 공식 목록 */
        OFFICIAL,
        /** 목록 밖의 저장소: 커뮤니티 칸, 개발자 옵션의 URL 추가 */
        REPOSITORY,
        /** 파일: 개발자 옵션을 켠 사람이 마켓에서 고른 것 ({@link PickedFile}), 디버그 명령으로 넣은 것 */
        FILE,
        /** 우분투의 Claude 가 만들어 폴더째 넘긴 것 (ADR-0064). id 가 늘 {@link Repository#MADE} 로 시작한다 */
        MADE
    }

    static final Origin FILE = new Origin(Kind.FILE, null), MADE = new Origin(Kind.MADE, null);
    /** 공식 목록에서 깐 것의 기록. 저장소는 남지 않는다 */
    static final String OFFICIAL_TEXT = "official";

    static Origin of(ExtensionEntry e) { return new Origin(e.official ? Kind.OFFICIAL : Kind.REPOSITORY, e.repository); }

    /**
     * 장부에 적힌 {@link #text} 를 도로 읽는다. {@link Offer#kept} 만 부른다. 공식이면 저장소는 모른다 (null).
     *
     * @return 꼴이 아니면 null
     */
    static Origin recorded(String text) {
        if (text.equals(OFFICIAL_TEXT)) return new Origin(Kind.OFFICIAL, null);
        if (text.equals(FILE.text())) return FILE;
        if (text.equals(MADE.text())) return MADE;
        Repository from = Repository.of(text);
        return from == null ? null : new Origin(Kind.REPOSITORY, from);
    }

    /** 엔진의 기록에 남는 글 (ext_engine.py 의 --origin) */
    String text() {
        return switch (kind) {
            case OFFICIAL -> OFFICIAL_TEXT;
            case FILE -> "file";
            case MADE -> "made";
            case REPOSITORY -> repository.toString();
        };
    }

    /** 공식 확장만 청할 수 있는 것을 청하면 깔지 않는 출처인가 ({@link Fit#trusted}) */
    boolean outside() { return kind == Kind.REPOSITORY || kind == Kind.MADE; }

    /** 장부나 기록의 {@link #text} 로 답하는 {@link #outside()} */
    static boolean outside(String text) {
        Origin o = recorded(text);
        return o != null && o.outside();
    }

    /**
     * 깔린 확장을 이 출처의 같은 id 가 이어도 되나. 목록 밖에서 깐 것이 같은 저장소 그대로 공식 목록에 오른 때만 출처가 바뀐다 (결정 85).
     *
     * @param installed 깔린 확장의 기록에 있는 {@link #text}
     */
    boolean continues(String installed) { return text().equalsIgnoreCase(installed) || kind == Kind.OFFICIAL && repository != null && installed.equalsIgnoreCase(repository.toString()); }

    /** 그 항목의 묶음을 받으면 {@link #continues} 일 것인가. 받기 전의 항목으로는 출처를 만들지 않고 이것만 답한다 (마켓의 표시) */
    static boolean continues(ExtensionEntry e, String installed) { return of(e).continues(installed); }

    /** 여기서 온 확장이 의존으로 데려와도 되는 출처인가 (규격 3.4 "어디서 찾나"). 확인하지 않은 저장소가 다른 확인하지 않은 저장소를 끌어오지 못하게 */
    boolean mayBring(Origin other) { return other.kind == Kind.OFFICIAL || other.text().equalsIgnoreCase(text()); }
}
