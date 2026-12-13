package io.github.gjaku1031.pocketop.report;

import java.io.IOException;

/**
 * 사람이 누른 문제 보고를 서버(#22)로 보내는 자리. 지금은 구현이 없고 부르는 곳도 없다: 보고는 파일로 저장하거나 공유하는 것으로 끝난다.
 * 붙일 때는 미리보기에 보인 글({@link Report#text})을 그대로 보낸다. 다시 모으면 사람이 보지 않은 줄이 나간다.
 */
public interface ReportSender {
    /** @return 보고 번호. GitHub 이슈 양식에는 이 번호와 {@link Report#summary} 만 간다 (결정 56) */
    String send(Report report) throws IOException;
}
