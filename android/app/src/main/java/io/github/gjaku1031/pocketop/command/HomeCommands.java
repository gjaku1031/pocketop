package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;

/**
 * 폰 홈과 모양의 명령 (ADR-0070 결정 2·3): 즐겨찾기 타일 만들기·지우기, 지난 알림 보기·지우기, 오른쪽 칸 열고 닫기,
 * 배경 사진, 타일 아이콘 이미지, 주소 열기. 폰 화면에서 같은 일을 하는 코드를 부른다 (구현은 앱의 {@link Port}).
 * <ul>
 * <li>즐겨찾기 만들기는 누르면 셸 명령이 도는 타일을 만들 수 있어 개발자 옵션 + 폰 허용(ADR-0070 결정 3, ADR-0058 결정 1 을 바꿈).</li>
 * <li>그림 파일은 게스트 경로로 받는다(폰 화면은 갤러리에서 고른다).</li>
 * <li>주소 열기는 게스트의 {@code pocketop-open} 과 같은 길이라 늘 된다.</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다 (HomeCommandsTest).
 */
public final class HomeCommands {
    /** 즐겨찾기의 종류: 명령줄 낱말 (저장하는 말과 같다, {@code favourite.Favourite.Kind}) */
    static final String[] KINDS = {"app", "keys", "command", "pc"};

    /** 폰 홈과 모양. 운영은 {@code ScreenFeatures}. 할 수 없으면 그 이유(앱의 언어), 됐으면 null */
    public interface Port {
        /**
         * 즐겨찾기 타일을 홈 끝에 만든다 (홈의 빈칸을 눌러 만드는 것과 같은 검사·저장).
         * @param kind  {@link #KINDS} 중 하나
         * @param name  타일 이름 (빈 글이면 할 일에서 짓는다)
         * @param value 앱은 데스크톱 항목 id, 단축키는 {@code Ctrl+Alt+T} 꼴, 명령은 셸 명령, PC 는 PC 의 이름이나 uuid
         * @return 할 수 없는 이유. 됐으면 null
         */
        String addFavourite(String kind, String name, String value);
        /**
         * @param id 즐겨찾기 타일 id ({@code fav:번호})
         * @return 지운다 (꾹 눌러 '삭제' 와 같다). 할 수 없는 이유, 됐으면 null
         */
        String removeFavourite(String id);
        /** @return 지난 알림: 줄마다 {시각, 제목, 결과}. 앞이 최근 */
        List<String[]> notices();
        /** @return 기다리는 요청의 수 (폰에서 답할 것) */
        int waiting();
        /** 지난 알림을 모두 지운다 (알림 페이지의 '모두 지우기') */
        void clearNotices();
        /**
         * @param on 폰 화면의 오른쪽 칸을 연다/닫는다 (설정 › 모양의 스위치와 같다)
         * @return 할 수 없는 이유. 됐으면 null
         */
        String side(boolean on);
        /**
         * @param guestPath 그림 파일의 게스트 경로. null 이면 배경 사진을 없앤다
         * @return 할 수 없는 이유. 됐으면 null
         */
        String wallpaper(String guestPath);
        /**
         * @param tile      홈 타일 id
         * @param guestPath 그림 파일의 게스트 경로. null 이면 기본 아이콘으로
         * @return 할 수 없는 이유. 됐으면 null
         */
        String tileIcon(String tile, String guestPath);
        /**
         * @param url 데스크톱 기본 브라우저의 새 탭에 열 주소 (http·https 만)
         * @return 할 수 없는 이유. 됐으면 null
         */
        String open(String url);
    }

    private HomeCommands() { }

    /**
     * @param cs   채울 명령 코어
     * @param port 폰 홈과 모양 (문서를 만들 때는 null)
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("favourite_add", Texts.get(R.string.cmd_favourite_add_title))
                .desc(Texts.get(R.string.cmd_favourite_add_desc))
                .choice("kind", Texts.get(R.string.cmd_favourite_kind), true, KINDS)
                .str("value", Texts.get(R.string.cmd_favourite_value))
                .phoneOnly()   // 명령 타일은 폰에서 셸 명령을 돌린다: 서버가 그것을 심지 못하게 (docs/REMOTE.md)
                .optNamed("name", Texts.get(R.string.cmd_favourite_name))
                .dangerous()
                .inTurn()
                .check(call -> {
                    if (java.util.Arrays.asList(KINDS).contains(call.str("kind"))) return null;
                    throw new Call.BadArgs(Texts.get(R.string.cmd_favourite_kind_bad, call.str("kind")));
                })
                .body(call -> MonitorCommands.done(port.addFavourite(call.str("kind"), call.str("name"), call.str("value")), R.string.cmd_favourite_added)));
        cs.add(Command.of("favourite_remove", Texts.get(R.string.cmd_favourite_remove_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_favourite_remove_desc))
                .str("tile", Texts.get(R.string.cmd_tile_arg))
                .inTurn()
                .body(call -> MonitorCommands.done(port.removeFavourite(call.str("tile")), R.string.cmd_favourite_removed)));
        cs.add(Command.of("notices_list", Texts.get(R.string.cmd_notices_list_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_notices_list_desc))
                .body(call -> {
                    StringBuilder sb = new StringBuilder(Texts.get(R.string.cmd_notices_waiting, port.waiting()));
                    List<String[]> ns = port.notices();
                    if (ns.isEmpty()) sb.append('\n').append(Texts.get(R.string.cmd_notices_none));
                    for (String[] n : ns) sb.append('\n').append(n[0]).append("  ").append(n[1]).append(n[2].isEmpty() ? "" : " — " + n[2]);
                    return Reply.ok(sb.toString());
                }));
        cs.add(Command.of("notices_clear", Texts.get(R.string.cmd_notices_clear_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_notices_clear_desc))
                .body(call -> { port.clearNotices(); return Reply.ok(Texts.get(R.string.notice_cleared)); }));
        cs.add(Command.of("side", Texts.get(R.string.cmd_side_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_side_desc))
                .choice("state", Texts.get(R.string.cmd_side_state), true, "on", "off")
                .inTurn()
                .body(call -> {
                    boolean on = call.bool("state", true);
                    return MonitorCommands.done(port.side(on), on ? R.string.cmd_side_opened : R.string.cmd_side_closed);
                }));
        cs.add(Command.of("wallpaper_set", Texts.get(R.string.cmd_wallpaper_set_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_wallpaper_set_desc))
                .path("path", Texts.get(R.string.cmd_picture_path))
                .inTurn()
                .body(call -> MonitorCommands.done(port.wallpaper(call.str("path")), R.string.cmd_wallpaper_done)));
        cs.add(Command.of("wallpaper_clear", Texts.get(R.string.cmd_wallpaper_clear_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_wallpaper_clear_desc))
                .inTurn()
                .body(call -> MonitorCommands.done(port.wallpaper(null), R.string.cmd_wallpaper_cleared)));
        cs.add(Command.of("tile_icon", Texts.get(R.string.cmd_tile_icon_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_tile_icon_desc))
                .str("tile", Texts.get(R.string.cmd_tile_arg))
                .path("path", Texts.get(R.string.cmd_picture_path))
                .inTurn()
                .body(call -> MonitorCommands.done(port.tileIcon(call.str("tile"), call.str("path")), R.string.cmd_tile_icon_done)));
        cs.add(Command.of("tile_icon_reset", Texts.get(R.string.cmd_tile_icon_reset_title)).grade(Grade.DEVELOPER).cli("tile icon-reset")
                .desc(Texts.get(R.string.cmd_tile_icon_reset_desc))
                .str("tile", Texts.get(R.string.cmd_tile_arg))
                .inTurn()
                .body(call -> MonitorCommands.done(port.tileIcon(call.str("tile"), null), R.string.cmd_tile_icon_reset_done)));
        cs.add(Command.of("open_url", Texts.get(R.string.cmd_open_title)).grade(Grade.ALWAYS).cli("open")
                .desc(Texts.get(R.string.cmd_open_desc))
                .str("url", Texts.get(R.string.cmd_open_arg))
                .body(call -> MonitorCommands.done(port.open(call.str("url")), R.string.cmd_opened)));
    }
}
