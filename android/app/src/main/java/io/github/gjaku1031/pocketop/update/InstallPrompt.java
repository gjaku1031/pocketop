package io.github.gjaku1031.pocketop.update;

import java.util.List;

/** 설치 직전 확인의 제목·본문 (예전 폰 확인창은 #303 에서 없앴다. 설치 확인은 MCP 의 폰 알림, #302) */
final class InstallPrompt {
    /** 확인창에 보여 줄 커밋 제목 수 */
    static final int MAX_COMMITS = 12;

    final String title, message;

    private InstallPrompt(String title, String message) { this.title = title; this.message = message; }

    /**
     * @param branch 깔린 빌드의 브랜치 (BuildConfig.DECK_BRANCH, 모르면 빈 문자열)
     */
    static InstallPrompt of(Release r, Installed installed, String branch) {
        StringBuilder msg = new StringBuilder();
        // 개발 빌드면 시험 중인 브랜치 빌드가 사라진다는 것부터 (#109)
        if (installed.devBuild) {
            msg.append("지금 개발 빌드").append(branch.isEmpty() ? "" : "(브랜치 " + branch + ")").append("가 깔려 있어 덮어씁니다.\n\n");
        }
        msg.append("설치하면 Pocketop 이 다시 시작되어 터미널·데스크탑 세션이 끊깁니다.");
        List<String> commits = r.commits;
        if (!commits.isEmpty()) {
            msg.append("\n\n바뀐 점");
            for (int i = 0; i < commits.size() && i < MAX_COMMITS; i++) msg.append("\n• ").append(commits.get(i));
            if (commits.size() > MAX_COMMITS) msg.append("\n… 외 ").append(commits.size() - MAX_COMMITS).append("개");
        }
        return new InstallPrompt("Pocketop " + r.versionCode + " 설치 (지금 " + installed.versionCode + ")", msg.toString());
    }
}
