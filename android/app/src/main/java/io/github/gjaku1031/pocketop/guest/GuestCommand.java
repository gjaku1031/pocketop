package io.github.gjaku1031.pocketop.guest;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 우분투에서 띄울 프로그램 하나 ({@link Guest#start}, {@link Guest#pty}). 작업 폴더는 우분투의 홈이고, 환경은 우분투의 기본 환경에 여기서 더하고 뺀 것이다.
 * <p>
 * 프로그램은 실행 파일(ELF)만 준다. 지금 판은 ld.so 로 띄우므로 스크립트의 {@code #!} 를 읽지 못하고 127 로 끝난다.
 * 스크립트는 {@code new GuestCommand("/usr/bin/bash", 스크립트, …)} 로 부른다 (tools/ci/guest-program-check.py 가 본다)
 */
public final class GuestCommand {
    final String program;
    final String[] args;
    /** 프로그램이 볼 제 이름 */
    String name;
    /** 더하거나 덮을 환경. 값이 null 이면 뺀다 */
    final Map<String, String> env = new LinkedHashMap<>();
    boolean phoneFiles, session, noInput, mergeError, dropError;

    /**
     * 띄울 것을 정한다.
     *
     * @param program 실행 파일의 절대 게스트 경로
     * @param args    넘길 인자
     */
    public GuestCommand(String program, String... args) {
        this.program = program;
        this.args = args;
        name = program.substring(program.lastIndexOf('/') + 1);
    }

    /**
     * 프로그램이 볼 제 이름(argv[0])을 바꾼다.
     *
     * @param name 이름. 셸은 {@code -} 로 시작하면 로그인 셸이 된다
     * @return this
     */
    public GuestCommand named(String name) { this.name = name; return this; }

    /**
     * 환경 변수를 더하거나 덮는다.
     *
     * @param key   이름
     * @param value 값
     * @return this
     */
    public GuestCommand env(String key, String value) { env.put(key, value); return this; }

    /**
     * 기본 환경에 있는 변수를 뺀다.
     *
     * @param key 이름
     * @return this
     */
    public GuestCommand without(String key) { env.put(key, null); return this; }

    /**
     * 폰의 파일을 보이게 한다 (설정 '우분투에서 폰 파일 쓰기' 가 켜져 있을 때). 사람이 쓰는 프로그램에만 부른다:
     * 앱이 스스로 돌리는 것에 부르면 그 실수가 폰의 파일에 닿는다
     *
     * @return this
     */
    public GuestCommand showPhoneFiles() { phoneFiles = true; return this; }

    /**
     * 데스크탑 세션의 폴더({@code XDG_RUNTIME_DIR})를 알려 준다: 세션이 남긴 것을 읽거나 세션에 말을 거는 프로그램에.
     *
     * @return this
     */
    public GuestCommand session() { session = true; return this; }

    /**
     * 표준 입력을 바로 끝난 것으로 준다.
     *
     * @return this
     */
    public GuestCommand noInput() { noInput = true; return this; }

    /**
     * 표준 오류를 표준 출력에 섞는다.
     *
     * @return this
     */
    public GuestCommand mergeError() { mergeError = true; return this; }

    /**
     * 표준 오류를 버린다.
     *
     * @return this
     */
    public GuestCommand dropError() { dropError = true; return this; }
}
