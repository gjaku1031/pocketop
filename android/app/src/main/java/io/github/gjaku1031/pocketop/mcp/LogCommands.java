package io.github.gjaku1031.pocketop.mcp;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 로그 명령 (#301 기능 표 "앱·터미널·데스크탑 로그 보기, 로그 내보내기 → MCP"): {@code log_read}·{@code log_export}.
 * 폰 덱의 '앱 로그'·'터미널 로그'·'데스크탑 로그' 타일이 보이던 것(logcat 의 Deck 줄)과 files/ 의 로그 파일 끝을 읽는다.
 * 줄마다 비밀 값(토큰·주소의 비밀)을 가린다 — 가리기는 {@link Port} 쪽이 한다 (로그 내보내기와 같은 규칙).
 */
public final class LogCommands {
    /** 로그를 읽는 곳. 운영은 logcat 과 앱의 files/ */
    public interface Port {
        /** logcat 의 Deck(이 앱 uid) 줄들, 오래된 것부터. tag 는 태그 정규식 (null 이면 전부) */
        List<String> logcat(String tag) throws IOException;
        /** 앱 files/ 아래 로그 파일의 끝부분 줄들. 파일이 없으면 null */
        List<String> file(String path) throws IOException;
        /** 진단용 로그 파일을 다운로드/Deck 에 만든다. 돌려주는 값: 저장한 자리 */
        String export() throws IOException;
    }

    static final int DEFAULT_LINES = 200, MAX_LINES = 2000, MAX_LINE = 400;

    /** 로그 종류: 이름 → {설명, logcat 태그 정규식 또는 "file:<경로>"} */
    static final Map<String, String[]> SOURCES = new LinkedHashMap<>();
    static {
        SOURCES.put("app", new String[]{"Pocketop 앱 전체 (logcat)", null});
        SOURCES.put("terminal", new String[]{"폰 터미널·herdr 준비·키 갈래", "Deck(Herdr|Keys|Ghostty|Session)"});
        SOURCES.put("desktop", new String[]{"우분투 데스크탑·컴포지터·소리 (logcat)", "DeckGui|DeckAudio|DroidDeckWayland"});
        SOURCES.put("moonlight", new String[]{"문라이트 스트림 (logcat, 최근 것만)", "DeckMoonlight"});
        SOURCES.put("moonlight_file", new String[]{"문라이트 기록 파일 (연결·10초 통계·끊김, 지금 파일의 끝 — 앞 파일은 stream.log.1)", "file:moonlight/stream.log"});
        SOURCES.put("update", new String[]{"Pocketop 업데이트", "DeckUpdate"});
        SOURCES.put("pacesetter", new String[]{"기준 화면", "DeckPacesetter"});
        SOURCES.put("mcp", new String[]{"MCP 서버·명령", "DeckMcp|Deck"});
        SOURCES.put("ubuntu_install", new String[]{"우분투 설치·갱신 로그 파일", "file:guest-install.log"});
        SOURCES.put("desktop_apps", new String[]{"데스크탑 앱 출력 파일 (KWin·plasmashell·Chrome)", "file:gui/app.log"});
        SOURCES.put("compositor", new String[]{"컴포지터 통계 파일 (10초마다 stats·pace)", "file:gui/wayland.log"});
    }

    private LogCommands() { }

    public static void add(Commands cs, Port port) {
        StringBuilder kinds = new StringBuilder();
        for (Map.Entry<String, String[]> e : SOURCES.entrySet()) kinds.append(kinds.length() > 0 ? ", " : "").append(e.getKey()).append(" = ").append(e.getValue()[0]);
        cs.add(Command.of("log_read", "로그 읽기")
                .desc("Pocketop 의 로그 끝부분을 읽는다. source: " + kinds + ". 비밀 값은 가려져 나온다.")
                .choice("source", "로그 종류", true, SOURCES.keySet().toArray(new String[0]))
                .optInt("lines", "끝에서 몇 줄 (기본 " + DEFAULT_LINES + ", 최대 " + MAX_LINES + ")")
                .optStr("grep", "이 정규식이 든 줄만")
                .readOnly()
                .body(call -> {
                    String[] src = SOURCES.get(call.str("source"));
                    if (src == null) throw new Call.BadArgs("모르는 로그 종류: " + call.str("source") + " — " + String.join(" | ", SOURCES.keySet()));
                    int n = Math.max(1, Math.min(MAX_LINES, call.integer("lines", DEFAULT_LINES)));
                    Pattern grep = null;
                    if (!call.str("grep").isEmpty()) {
                        try { grep = Pattern.compile(call.str("grep")); }
                        catch (PatternSyntaxException e) { throw new Call.BadArgs("grep 정규식을 읽지 못했어요: " + call.str("grep")); }
                    }
                    List<String> all = src[1] != null && src[1].startsWith("file:") ? port.file(src[1].substring(5)) : port.logcat(src[1]);
                    if (all == null) return Reply.ok("기록이 없어요 (" + src[0] + ": 파일이 아직 없음)");
                    List<String> kept = new ArrayList<>();
                    for (String l : all) if (grep == null || grep.matcher(l).find()) kept.add(l.length() > MAX_LINE ? l.substring(0, MAX_LINE) + "…" : l);
                    int from = Math.max(0, kept.size() - n);
                    if (kept.isEmpty()) return Reply.ok("기록이 없어요 (" + src[0] + (grep != null ? ", grep " + grep.pattern() : "") + ")");
                    // 잘린 만큼을 알린다: 앞의 줄이 소리 없이 사라지지 않게
                    String head = from > 0 ? "(앞의 " + from + "줄은 생략 — lines 를 늘리거나 grep 으로 좁히세요)\n" : "";
                    return Reply.ok(head + String.join("\n", kept.subList(from, kept.size())));
                }));
        cs.add(Command.of("log_export", "로그 내보내기")
                .desc("진단용 로그 파일 하나(Pocketop 판·기기, logcat, 데스크탑 로그 끝)를 폰의 다운로드/Pocketop 폴더에 만든다. 게스트에서는 /sdcard/Download/Pocketop/ 에 보인다.")
                .body(call -> Reply.ok("로그를 저장했어요: " + port.export() + " (남에게 보내기 전에 열어 보고 지울 것은 지워 주세요)")));
    }
}
