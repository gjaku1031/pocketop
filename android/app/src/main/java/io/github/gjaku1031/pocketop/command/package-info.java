/**
 * 명령줄 {@code pocketop}: 앱의 기능을 명령 하나로 부르는 입구와 등급 (ADR-0070, PRD 결정 108~124). 목록은 docs/COMMANDS.md (생성물).
 *
 * <h2>한 명령이 지나는 길</h2>
 * <pre>
 *  우분투의 /usr/local/bin/pocketop (guest/assets/linux/pocketop)
 *        │  유닉스 소켓 /run/pocketop/pocketop.sock, 줄 단위 JSON
 *        ▼
 *  CommandSocket ── 첫 줄 토큰(CommandToken) ── 요청 {"argv":[…]}
 *        │          └─ 첫 줄이 원격 통로 토큰이면 (remote.RemoteTunnel, docs/REMOTE.md) 입구 = REMOTE, 서버 이름을 단다
 *        ▼
 *  Exchange(입구 = GUEST)        ◀── adb 디버그 인텐트 pocketop "…" 도 같은 길 (입구 = ADB, PocketopCommands.debug)
 *        │  Commands.parse(argv): 가장 긴 명령 이름 + 인자, NotCommands 에 걸리면 끝 6
 *        ▼
 *  Commands.run ── Gate.refuse(명령, 입구): 등급 검사 한 곳 ── Command 의 몸통 (command/*Commands, 기능의 Port)
 *        ▼
 *  Reply(ok·exit·text) ─▶ {"progress":…} 줄들, 끝 줄 {"ok","exit","command","text"}
 * </pre>
 * 설정 화면(ScreenCalls, 입구 SCREEN)도 같은 {@code Commands.run} 을 지난다. 스프링에 견주면
 * {@code Commands} 가 디스패처, {@code Command} 가 핸들러 선언, {@link io.github.gjaku1031.pocketop.command.Gate} 가 모든 요청 앞의 인가 필터다.
 *
 * <h2>등급 ({@link io.github.gjaku1031.pocketop.command.Grade})</h2>
 * <ul>
 * <li>늘: 상태·설정 보기·알림 보내기. 게스트의 아무 프로그램이나.</li>
 * <li>개발자 옵션: 바꾸는 일. 폰의 개발자 옵션이 켜져 있어야 한다. debug 빌드도 같다.</li>
 * <li>개발자 옵션 + 폰 허용: 지우거나 되돌리기 어려운 일. 그때마다 폰 모달의 '허용'.</li>
 * <li>명령 없음: 개발자 옵션 켜기, 무선 디버깅 켜기, 비밀값 넣기, 마이크 소리 꺼내기 ({@link io.github.gjaku1031.pocketop.command.NotCommands}).
 *     그 일을 켜는 설정 열쇠는 명령으로 바뀌지 않는 열쇠({@code settings.CommandLocked})라 설정 명령·설정 가져오기·백업 가져오기로도 돌아가지 못한다.</li>
 * </ul>
 * 설정 화면은 사람이 직접 누른 것이라 등급을 보지 않는다.
 * <p>
 * 한계: 우분투(게스트)는 앱과 같은 uid 로 돌아 앱의 파일(설정 저장소·토큰)을 직접 읽고 고칠 수 있다. 등급은 실수로 부르는 것을 막는 문턱이고,
 * 뜻을 품은 프로그램까지 막는 것은 폰에서 사람이 누르는 '허용'과 폰 화면뿐이다. 예: 게스트가 설정 저장소 파일에 무선 디버깅 켬을 직접 쓰면 앱이 다음에 뜰 때 그 값을 따른다.
 *
 * <h2>새 명령을 더하려면</h2>
 * 기능의 {@code *Commands.add} 에 {@code Command.of(이름, 제목).grade(…)} 를 선언하고 {@link io.github.gjaku1031.pocketop.command.CommandCatalog#fill} 에 넣는다.
 * 명령줄 이름은 이름의 {@code _} 를 빈칸으로 바꾼 것이고 {@code .cli("…")} 로 바꾼다. 도움말·docs/COMMANDS.md 는 선언에서 나온다
 * ({@code tools/dev/commands-doc.sh} 로 다시 만들고, 단위 시험 CommandsDocTest 가 견준다).
 *
 * <h2>스레드</h2>
 * 소켓은 연결마다 뒷 스레드 하나(GuestSocket). 몸통은 그 스레드에서 돌고, 폰 허용·비밀값은 그 스레드가 기다린다. 메인 스레드에서 부르지 않는다.
 */
package io.github.gjaku1031.pocketop.command;
