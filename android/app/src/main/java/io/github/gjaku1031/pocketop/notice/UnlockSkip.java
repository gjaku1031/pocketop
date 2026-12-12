package io.github.gjaku1031.pocketop.notice;

/**
 * 개발판의 '생체 확인 건너뛰기' (결정 87): 실기 자동 시험이 사람 손 없이 허용까지 가게 한다. 개발자 옵션 화면(#15)이 이 값을 켜고 끈다.
 * <ul>
 * <li>정식판에서는 켜 달라고 해도 꺼진 채다.</li>
 * <li>메모리에만 둔다. 앱이 다시 뜨면 꺼지고, 앱 파일을 쓸 수 있는 게스트 프로그램(같은 uid)이 파일로 켜지 못한다.</li>
 * <li>Deck 설정({@code DeckSettings})이 아니다. 그랬다면 MCP 의 settings_set 이 켤 수 있다.</li>
 * </ul>
 */
public final class UnlockSkip {
    private final boolean devBuild;
    private volatile boolean on;

    /** @param devBuild 개발판인가 (운영은 {@code BuildConfig.DEBUG}) */
    public UnlockSkip(boolean devBuild) { this.devBuild = devBuild; }

    /** 돌려주는 값: 지금 켜졌는지 */
    public boolean set(boolean want) {
        on = want && devBuild;
        return on;
    }

    public boolean on() { return on; }
}
