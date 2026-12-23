package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.log.Logcat;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 로그 명령 (앱·터미널·데스크탑 로그 보기, 로그 내보내기): {@code log read}·{@code log export}.
 * 폰 화면의 '앱 로그'·'터미널 로그'·'데스크탑 로그' 타일이 보이던 것(logcat 의 Pocketop 줄)과 files/ 의 로그 파일 끝을 읽는다.
 * 줄마다 비밀 값(토큰·주소의 비밀)을 가린다 — 가리기는 {@link Port} 쪽이 한다 (로그 내보내기와 같은 규칙).
 */
public final class LogCommands {
    /** 로그를 읽는 곳. 운영은 logcat 과 앱의 files/ */
    public interface Port {
        /**
         * logcat 의 Pocketop(이 앱 uid) 줄들을 읽는다.
         *
         * @param tag 태그 정규식, null 이면 전부
         * @return 줄들, 오래된 것부터
         * @throws IOException logcat 을 읽지 못했다
         */
        List<String> logcat(String tag) throws IOException;
        /**
         * 앱 files/ 아래 로그 파일의 끝부분 줄들을 읽는다.
         *
         * @param path files/ 아래 경로. / 로 끝나면 그 폴더의 날짜별 .log 가운데 새것 둘 (자정 뒤에도 앞이 보이게)
         * @return 줄들, 파일이 없으면 null
         * @throws IOException 읽지 못했다
         */
        List<String> file(String path) throws IOException;
        /**
         * 문제 보고의 화면 기록 묶음을 지금 모은다 (일꾼 상주가 시스템 로그에서 고른 줄, 모드 표, 상주의 기록).
         *
         * @return 보고와 똑같이 가린 줄들. 모으지 못했으면 그 까닭 한 줄이 든다
         */
        List<String> display();
        /**
         * 문제 보고와 같은 글(ADR-0047)을 다운로드/Pocketop 에 파일로 만든다.
         *
         * @return 저장한 자리 (사람이 읽는 경로)
         * @throws IOException 쓰지 못했다
         */
        String export() throws IOException;
    }

    static final int DEFAULT_LINES = 200, MAX_LINES = 2000, MAX_LINE = 400;

    /** @param label 설명 글의 번호. @param where logcat 태그 정규식(null 이면 전부) 또는 "file:<경로>", {@link #DISPLAY} */
    record Source(int label, String where) {
        String text() { return Texts.get(label); }
    }

    /** 로그 종류: 이름 → 어디 것인지 */
    static final Map<String, Source> SOURCES = new LinkedHashMap<>();
    /** 앱의 로그가 아니라 문제 보고의 화면 기록 묶음 */
    private static final String DISPLAY = "display:";
    static {
        SOURCES.put("app", new Source(R.string.log_app, null));
        SOURCES.put("terminal", new Source(R.string.log_terminal, "Pocketop(Keys|Ghostty|Session)"));
        SOURCES.put("desktop", new Source(R.string.log_desktop, "PocketopGui|PocketopAudio|DroidDeckWayland"));
        SOURCES.put("moonlight", new Source(R.string.log_moonlight, "PocketopMoonlight"));
        SOURCES.put("moonlight_file", new Source(R.string.log_moonlight_file, "file:moonlight/log/"));
        SOURCES.put("update", new Source(R.string.log_update, "PocketopUpdate"));
        SOURCES.put("pacesetter", new Source(R.string.log_pacesetter, "PocketopPacesetter"));
        SOURCES.put("command", new Source(R.string.log_command, "PocketopCommand|Pocketop"));
        SOURCES.put("ubuntu_install", new Source(R.string.log_ubuntu_install, "file:guest-install.log"));
        SOURCES.put("desktop_apps", new Source(R.string.log_desktop_apps, "file:gui/app.log"));
        SOURCES.put("compositor", new Source(R.string.log_compositor, "file:gui/wayland.log"));
        SOURCES.put("display", new Source(R.string.log_display, DISPLAY));
    }

    private LogCommands() { }

    /**
     * logcat 을 돌린다. 실행하지 못하면 그렇게 말한다: 예외 종류로 고른 글(권한 없음)은 "파일이면 다시 선택하라" 고 해 맞지 않는다.
     *
     * @param argv 프로그램과 인자
     * @param pick 담을 줄
     * @return 담은 줄들
     * @throws ShownFailure 이 폰의 logcat 을 실행하지 못했다
     */
    static List<String> runLogcat(List<String> argv, Predicate<String> pick) throws IOException {
        try {
            return Logcat.read(argv, pick);
        } catch (Logcat.NotRun e) {
            throw new ShownFailure(Texts.get(R.string.log_no_logcat), e);
        }
    }

    /**
     * 로그 명령({@code log read}·{@code log export})을 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 로그를 읽는 곳
     */
    public static void add(Commands cs, Port port) {
        StringBuilder kinds = new StringBuilder();
        for (Map.Entry<String, Source> e : SOURCES.entrySet()) kinds.append(kinds.length() > 0 ? ", " : "").append(e.getKey()).append(" = ").append(e.getValue().text());
        cs.add(Command.of("log_read", Texts.get(R.string.log_read_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.log_read_desc, kinds))
                .choice("source", Texts.get(R.string.log_read_source), true, SOURCES.keySet().toArray(new String[0]))
                .optInt("lines", Texts.get(R.string.log_read_lines, DEFAULT_LINES, MAX_LINES))
                .optStr("grep", Texts.get(R.string.log_read_grep))
                .body(call -> {
                    Source src = SOURCES.get(call.str("source"));
                    if (src == null) throw new Call.BadArgs(Texts.get(R.string.log_unknown, call.str("source"), String.join(" | ", SOURCES.keySet())));
                    int n = Math.max(1, Math.min(MAX_LINES, call.integer("lines", DEFAULT_LINES)));
                    Pattern grep = null;
                    if (!call.str("grep").isEmpty()) {
                        try { grep = Pattern.compile(call.str("grep")); }
                        catch (PatternSyntaxException e) { throw new Call.BadArgs(Texts.get(R.string.log_bad_grep, call.str("grep"))); }
                    }
                    List<String> all = DISPLAY.equals(src.where) ? port.display() : src.where != null && src.where.startsWith("file:") ? port.file(src.where.substring(5)) : port.logcat(src.where);
                    if (all == null) return Reply.ok(Texts.get(R.string.log_no_file, src.text()));
                    List<String> kept = new ArrayList<>();
                    for (String l : all) if (grep == null || grep.matcher(l).find()) kept.add(l.length() > MAX_LINE ? l.substring(0, MAX_LINE) + "…" : l);
                    int from = Math.max(0, kept.size() - n);
                    if (kept.isEmpty()) return Reply.ok(Texts.get(R.string.log_empty, src.text() + (grep != null ? ", grep " + grep.pattern() : "")));
                    // 잘린 만큼을 알린다: 앞의 줄이 소리 없이 사라지지 않게
                    String head = from > 0 ? Texts.get(R.string.log_cut, from) + "\n" : "";
                    return Reply.ok(head + String.join("\n", kept.subList(from, kept.size())));
                }));
        cs.add(Command.of("log_export", Texts.get(R.string.log_export_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.log_export_desc))
                .body(call -> Reply.ok(Texts.get(R.string.log_exported, port.export()))));
    }
}
