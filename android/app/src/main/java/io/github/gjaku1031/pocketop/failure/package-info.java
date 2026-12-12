/**
 * 실패 문구 (#288): 사용자에게 보이는 실패 한 줄. 예외 원문(클래스 이름·영어 메시지)은 앱 로그(Claude 에게 '앱 로그 봐 줘', MCP log_read)에만 남기고,
 * 화면에는 무엇이 안 됐는지와 원인별로 할 일을 한국어로 보인다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.failure.FailureText}: 예외 → 사용자 한 줄 + 로그. 앱에서 예외를 글로 바꾸는 단 한 곳 (CI tools/ci/error-text-check.py).</li>
 * <li>{@link io.github.gjaku1031.pocketop.failure.ShownFailure}: 던질 때부터 사용자 말로 쓴 실패. 그 글은 그대로 보인다.</li>
 * </ul>
 * 다른 Deck 패키지에 기대지 않는다 (guest·herdr·update 가 모두 쓴다).
 */
package io.github.gjaku1031.pocketop.failure;
