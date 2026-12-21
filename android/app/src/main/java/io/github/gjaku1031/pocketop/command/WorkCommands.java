package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 진행 중인 일·Wine 상태·화면 찍기 (ADR-0070 결정 2).
 * <ul>
 * <li>{@code job list}·{@code job stop}: 명령줄을 끊어도 앱의 일은 끝까지 간다 (MCP 의 tasks/cancel 은 없앴다). 무엇이 돌고 있는지 보고,
 *     폰 화면에서 멈출 수 있는 일(우분투 다시 설치의 '중지', 게임 스트리밍 페어링 취소)은 같은 길로 멈춘다. 우분투 갱신·데스크톱 설치는
 *     apt 잠금이 남으므로 화면에서도 멈추지 않는다.</li>
 * <li>{@code screen shot}: 셸 권한(무선 디버깅 페어링)이 있으면 그 화면 전체, 없으면 Pocketop 창만 찍는다 (기획서 결정 110, 12-20).
 *     찍은 그림에 폰의 다른 앱 화면이 담길 수 있어 개발자 옵션 + 폰 허용이다.</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다 (WorkCommandsTest).
 */
@android.annotation.SuppressLint("SdCardPath")   // 저장 경로는 게스트 안의 이름이다: 게스트와 폰의 셸이 같은 /sdcard 를 본다 (GuestPath)
public final class WorkCommands {
    /** 찍을 화면 */
    static final String[] SCREENS = {"monitor", "phone"};

    /** 진행 중인 일과 화면 찍기. 운영은 {@code ScreenFeatures} */
    public interface Port {
        /** @return 지금 도는 일들 (우분투 일·예약한 일·폰에서 기다리는 것·페어링), 여러 줄. 없으면 빈 글 */
        String running();
        /**
         * 멈출 수 있는 일을 멈춘다.
         * @return 멈춘 일의 이름들 (한 줄). 멈춘 것이 없으면 null
         */
        String stop();
        /** @return Wine 상태 한 줄 (켜짐·꺼짐, 데스크톱이 있는지, 켜고 끄는 중인지) */
        String wine();
        /**
         * 화면을 PNG 로 찍어 폰 저장소에 둔다.
         * @param screen    {@link #SCREENS} 중 하나
         * @param guestPath 저장할 게스트 경로 ({@code /sdcard/…}, {@code .png}). 빈 글이면 {@code /sdcard/Pictures/Pocketop/} 아래 시각 이름
         * @return 찍은 결과 한 줄 (저장한 경로와 길: 화면 전체·Pocketop 창만)
         * @throws Exception 찍지 못함 (사용자에게 보일 이유는 {@code failure.ShownFailure})
         */
        String shot(String screen, String guestPath) throws Exception;
    }

    private WorkCommands() { }

    /**
     * 일 목록·화면 찍기 명령을 넣는다.
     *
     * @param cs   채울 명령 코어
     * @param port 진행 중인 일과 화면 찍기 (문서를 만들 때는 null)
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("job_list", Texts.get(R.string.cmd_job_list_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_job_list_desc))
                .body(call -> {
                    String r = port.running();
                    return Reply.ok(r == null || r.isEmpty() ? Texts.get(R.string.cmd_job_none) : r);
                }));
        cs.add(Command.of("job_stop", Texts.get(R.string.cmd_job_stop_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_job_stop_desc))
                .body(call -> {
                    String stopped = port.stop();
                    return stopped == null ? Reply.fail(Texts.get(R.string.cmd_job_nothing_to_stop)) : Reply.ok(Texts.get(R.string.cmd_job_stopped, stopped));
                }));
        cs.add(Command.of("wine_status", Texts.get(R.string.cmd_wine_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_wine_status_desc))
                .body(call -> Reply.ok(port.wine())));
        cs.add(Command.of("screen_shot", Texts.get(R.string.cmd_shot_title))
                .desc(Texts.get(R.string.cmd_shot_desc))
                .choice("screen", Texts.get(R.string.cmd_shot_screen), false, SCREENS)
                .optPath("path", Texts.get(R.string.cmd_shot_path))
                .dangerous()
                .warn(call -> Texts.get(R.string.cmd_shot_warn, call.str("screen").isEmpty() ? SCREENS[0] : call.str("screen"),
                        call.has("path") && !call.str("path").isEmpty() ? call.str("path") : SHOT_DIR + "…", SHOT_DIR))
                .check(call -> {
                    String s = call.str("screen");
                    if (!s.isEmpty() && !java.util.Arrays.asList(SCREENS).contains(s)) throw new Call.BadArgs(Texts.get(R.string.cmd_shot_screen_bad, s));
                    return call.str("path").isEmpty() ? null : shotPathProblem(call.str("path"));
                })
                .body(call -> Reply.ok(port.shot(call.str("screen").isEmpty() ? SCREENS[0] : call.str("screen"), call.str("path")))));
    }

    /**
     * 화면 찍기를 두는 폴더 (게스트와 폰의 셸에서 같은 경로). 이 폴더 밖에는 쓰지 않는다: 셸(shell uid)은 남의 앱 폴더({@code /sdcard/Android/data/…})도 쓸 수 있어서다.
     * 폴더에 {@link #NO_MEDIA} 를 두어 갤러리·사진 권한 앱·사진 백업에 잡히지 않게 한다 (찍힌 것에는 스트리밍 PC 화면·다른 앱이 담긴다, 보안 리뷰 R1).
     */
    public static final String SHOT_DIR = "/sdcard/Pictures/Pocketop/shots/";
    /** 셸이 없고 '우분투에서 폰 파일 쓰기' 도 꺼져 있을 때 두는 곳: 우분투의 임시 폴더 (게스트 경로) */
    public static final String SHOT_DIR_UBUNTU = "/tmp/pocketop-shots/";
    /** 미디어 색인에서 빼는 표시 파일 */
    public static final String NO_MEDIA = ".nomedia";

    /** {@link #shellShot} 이 찍을 화면을 찾지 못했을 때 내는 낱말 */
    public static final String NO_DISPLAY = "POCKETOP_NO_DISPLAY";

    /**
     * 셸(무선 디버깅)로 화면을 찍는 명령 한 줄. 화면 번호는 기기마다 달라 SurfaceFlinger 에서 찾는다: 폰은 HWC display 0, 모니터는 그 밖의 첫 화면
     * (개발 컴퓨터의 {@code tools/debug/shot.sh} 와 같은 규칙).
     * @param monitor   모니터를 찍는다 (아니면 폰 화면)
     * @param guestPath {@link #shotPathProblem} 을 지난 {@code /sdcard/…png} 경로 (셸에서도 같은 경로다)
     * @return 셸 명령
     */
    public static String shellShot(boolean monitor, String guestPath) {
        if (shotPathProblem(guestPath) != null) throw new IllegalArgumentException("찍을 경로의 꼴이 틀림");
        String dir = guestPath.substring(0, guestPath.lastIndexOf('/'));
        return "id=$(dumpsys SurfaceFlinger --display-id | awk '/^Display [0-9]+ \\(HWC display/ && (/HWC display 0\\)/ == " + (monitor ? 0 : 1) + ") { print $2; exit }'); "
                + "if [ -z \"$id\" ]; then echo " + NO_DISPLAY + "; else mkdir -p '" + dir + "' && touch '" + dir + "/" + NO_MEDIA + "' && screencap -p -d \"$id\" '" + guestPath + "'; fi";
    }

    /**
     * 화면 찍기의 저장 경로를 본다. {@link #SHOT_DIR} 바로 아래의 {@code 이름.png} 만 받는다 (하위 폴더·숨은 파일 없음). 셸 명령에 그대로 넣으므로 글자를 좁힌다.
     * @param guestPath 사람이 준 게스트 경로
     * @return 받을 수 없는 이유. 받을 수 있으면 null
     */
    static String shotPathProblem(String guestPath) {
        String p = GuestPath.guest("/home/ubuntu", guestPath);
        String name = p.startsWith(SHOT_DIR) ? p.substring(SHOT_DIR.length()) : "";
        if (!name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,99}\\.png")) return Texts.get(R.string.cmd_shot_path_bad, guestPath, SHOT_DIR);
        return null;
    }
}
