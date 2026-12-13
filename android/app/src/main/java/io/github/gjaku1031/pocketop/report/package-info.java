/**
 * 문제 보고와 깊은 진단 (#29, ADR-0047): 모으기 → 가리기 → 미리보기 → 파일로 저장·공유.
 * 사람이 누른 보고는 앱이 보내지 않는다. 보낼 때는 {@link io.github.gjaku1031.pocketop.report.ReportSender} 에 붙인다.
 * <p>
 * 크래시 자동 보고 (#23, ADR-0056): 동의했을 때만 {@link io.github.gjaku1031.pocketop.report.AndroidCrash} 가 서버로 보낸다.
 */
package io.github.gjaku1031.pocketop.report;
