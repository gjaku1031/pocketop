/**
 * 문제 보고와 깊은 진단 (#29, ADR-0047): 모으기 → 가리기 → 미리보기 → 파일로 저장·공유.
 * 앱은 보고를 보내지 않는다: 사람이 저장하거나 공유를 골라야 폰 밖으로 나간다.
 * <p>
 * 죽은 자리 (#23): {@link io.github.gjaku1031.pocketop.report.AndroidCrash} 가 폰에만 남기고, 문제 보고의 '앱이 꺼진 기록' 묶음에 든다.
 * 앱이 저절로 서버로 보내는 크래시 보고는 0.6.0 에서 없앴다 (결정 115).
 */
package io.github.gjaku1031.pocketop.report;
