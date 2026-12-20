/**
 * 일꾼 상주 (docs/adr/0073): 모니터가 꽂힌 동안의 셸 일(메모리 정리·기준 화면·폰 사용량)을 셸 uid 의 상주에게 정해 둔 일로만 맡긴다.
 * <p>
 * <b>두 프로세스에서 돈다.</b>
 * <ul>
 * <li>셸 uid 의 상주 ({@code app_process} 로 이 APK 의 {@link io.github.gjaku1031.pocketop.shellworker.ShellWorkerMain} 을 띄운다):
 *   문을 열고 {@link io.github.gjaku1031.pocketop.shellworker.WorkerRequest#parse} 가 받아 준 부탁만
 *   {@link io.github.gjaku1031.pocketop.shellworker.WorkerJobs} 로 한다. 횟수는 {@link io.github.gjaku1031.pocketop.shellworker.WorkerLimits}.</li>
 * <li>앱 (메인 프로세스): {@link io.github.gjaku1031.pocketop.shellworker.ShellWorker} 가 셸 권한(게스트 adb, ADR-0025)으로 상주를 띄우고
 *   문({@link io.github.gjaku1031.pocketop.shellworker.WorkerDoor})으로 맡긴다. 닿지 않으면 부른 기능이 예전의 셸 길로 간다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.shellworker;
