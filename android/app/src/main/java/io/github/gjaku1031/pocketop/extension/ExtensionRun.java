package io.github.gjaku1031.pocketop.extension;

import java.util.List;
import java.util.Locale;

/**
 * 사람이 누르거나 값을 바꾸면 도는 확장의 프로그램 하나의 이름 (규격 3.5·3.6·3.8). 명령(argv)은 들고 다니지 않는다: 엔진이 이 이름으로
 * 깔 때 허락받은 기록에서 찾는다 (ext_engine.py 의 launch, ADR-0050).
 *
 * 알림의 줄을 눌러 도는 것({@link Kind#OPEN}, #195)만은 명령을 들고 다닌다: 확장이 알릴 때 적은 것이고, 엔진은 그 첫 낱말이 확장이 {@code commands} 로
 * 내놓은 제 명령일 때만 돌린다.
 *
 * @param id   타일·위젯·설정 항목의 id (확장 안에서). {@link Kind#OPEN} 이면 명령의 이름
 * @param argv {@link Kind#OPEN} 의 명령과 인자. 다른 것은 빈 목록
 */
public record ExtensionRun(String ext, Kind kind, String id, How how, List<String> argv) {
    /** 이름은 둘 다 엔진의 {@code run} 에 주는 것과 같다 */
    public enum Kind { TILE, WIDGET, SETTING, /** 알림 목록의 줄 (규격 4.3 의 notify --open) */ OPEN; private final String word = name().toLowerCase(Locale.ROOT); }

    public ExtensionRun { argv = List.copyOf(argv); }

    public ExtensionRun(String ext, Kind kind, String id, How how) { this(ext, kind, id, how, List.of()); }

    /** 알림의 줄을 누르면 화면 없이 도는 확장의 제 명령 */
    public static ExtensionRun open(String ext, List<String> argv) { return new ExtensionRun(ext, Kind.OPEN, argv.get(0), How.GUEST, argv); }

    public enum How {
        /** 화면 없이 */ GUEST, /** 폰 터미널에서 */ TERMINAL, /** 모니터를 채우는 프로그램 */ MONITOR, /** {@link #MONITOR} 대신 떠 있는 데스크탑에 */ DESKTOP,
        /** 설정값이 바뀐 뒤 */ APPLY, /** 설정의 단추 */ RUN;
        private final String word = name().toLowerCase(Locale.ROOT);
    }

    /** 그 프로그램과 그것이 낳은 모든 프로세스의 환경에 남는 표시 (ext_engine.py 의 POCKETOP_RUN). 컴포지터도 이것으로 창을 가른다 */
    public String mark() { return (kind == Kind.OPEN ? kind.word : kind.word + "-" + how.word) + ":" + ext + "/" + id; }

    /** 엔진의 인자 */
    List<String> args() {
        if (kind != Kind.OPEN) return List.of("run", ext, kind.word, id, how.word);
        List<String> out = new java.util.ArrayList<>(List.of("run", ext, kind.word));
        out.addAll(argv);
        return out;
    }

    /** 사람이 타일이나 위젯, 알림의 줄로 연 프로그램의 실행 표시인가. 설정값을 입히는 것과 저절로 도는 것은 아니다 */
    static boolean opened(String mark) { return mark.startsWith(Kind.TILE.word + "-") || mark.startsWith(Kind.WIDGET.word + "-") || mark.startsWith(Kind.OPEN.word + ":"); }

    /** 실행 표시 (서비스의 것도) 의 확장 */
    static String ext(String mark) { return mark.substring(mark.indexOf(':') + 1, Math.max(mark.indexOf(':') + 1, mark.lastIndexOf('/'))); }
}
