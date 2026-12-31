package io.github.gjaku1031.pocketop.relay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 게스트에서 돌릴 프로그램 하나: 무엇을, 누구로, 어디서, 어떤 환경으로. {@link Relay#start} 에 넘긴다. */
public final class RelayCommand {
    private final List<String> argv;
    private final Map<String, String> env = new TreeMap<>();
    private String user;
    private String cwd;
    private int[] size;
    private boolean mergeErrors;

    /**
     * 셸을 거치지 않고 바로 띄울 프로그램.
     *
     * @param argv 프로그램과 인자. 프로그램은 게스트의 PATH 에서 찾는다
     */
    public RelayCommand(List<String> argv) { this.argv = List.copyOf(argv); }

    /**
     * 셸을 거치지 않고 바로 띄울 프로그램.
     *
     * @param argv 프로그램과 인자
     */
    public RelayCommand(String... argv) { this(List.of(argv)); }

    /**
     * 돌릴 사용자. 부르지 않으면 데스크탑의 사용자 {@code ubuntu}.
     *
     * @param name 게스트의 계정 이름 ({@code root} 등)
     * @return 이것
     */
    public RelayCommand user(String name) {
        user = name;
        return this;
    }

    /**
     * 시작 폴더. 부르지 않으면 그 사용자의 홈.
     *
     * @param path 게스트의 절대 경로
     * @return 이것
     */
    public RelayCommand cwd(String path) {
        cwd = path;
        return this;
    }

    /**
     * 환경 변수를 더하거나 바꾼다. HOME·PATH·LANG 같은 것은 게스트가 채운다.
     *
     * @param name  이름
     * @param value 값
     * @return 이것
     */
    public RelayCommand env(String name, String value) {
        env.put(name, value);
        return this;
    }

    /**
     * 터미널(pty)에서 돌린다. 표준 오류는 표준 출력에 섞여 온다.
     *
     * @param cols   칸 수
     * @param rows   줄 수
     * @param xpixel 가로 픽셀, 모르면 0
     * @param ypixel 세로 픽셀, 모르면 0
     * @return 이것
     */
    public RelayCommand terminal(int cols, int rows, int xpixel, int ypixel) {
        size = new int[] {cols, rows, xpixel, ypixel};
        return this;
    }

    /**
     * 표준 오류를 표준 출력에 쓴 차례대로 섞는다. 게스트가 섞는다 ({@code ProcessBuilder.redirectErrorStream} 과 같다).
     *
     * @return 이것
     */
    public RelayCommand mergeErrors() {
        mergeErrors = true;
        return this;
    }

    boolean isTerminal() { return size != null; }

    boolean mergesErrors() { return mergeErrors; }

    JSONObject head() {
        JSONArray s = null;
        if (size != null) {
            s = new JSONArray();
            for (int v : size) s.put(v);
        }
        return Lines.object("open", size == null ? "run" : "pty", "argv", new JSONArray(argv), "user", user, "cwd", cwd,
                "env", env.isEmpty() ? null : new JSONObject(env), "size", s, "merge", mergeErrors ? true : null);
    }
}
