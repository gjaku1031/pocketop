package io.github.gjaku1031.pocketop.notify;

import io.github.gjaku1031.pocketop.favourite.Favourite;

import java.util.function.LongSupplier;

/**
 * 알림 하나를 받아 다듬고 폰에 띄운다. 쏟아짐은 {@link NotifyFlood} 가 막는다.
 * 글은 믿지 않는 곳(게스트의 아무 프로그램)에서 온다: 제어 문자를 지우고 길이를 자른다. 앱의 글인 척하지 못하게 폰 알림에는 '명령줄 알림' 이 함께 보인다
 * ({@link AndroidPhoneNotify}). 안드로이드 API 를 쓰지 않는다 (NotifierTest).
 */
public final class Notifier {
    /** 제목·글·묶음 이름의 상한 (글자). 폰 알림의 한 줄과 펼친 글에 들어와 읽을 만한 길이 */
    public static final int TITLE = 80, TEXT = 500, GROUP = 40;

    /** 폰의 알림. 운영은 {@link AndroidPhoneNotify}, 시험은 가짜 */
    public interface Phone {
        /**
         * 폰에서 알림을 받을 수 있는지 본다. 꺼져 있어도 오른쪽 칸에는 쌓는다.
         *
         * @return 폰에서 이 알림 채널(또는 앱의 알림 전체)이 켜져 있는가
         */
        boolean enabled();
        /**
         * 그림을 푼다. 바이트와 가로·세로는 이미 보았다 ({@link Picture#png}).
         * @param png PNG 바이트
         * @return 푼 그림. 깨져서 풀지 못하면 null
         */
        Picture decode(byte[] png);
        /**
         * 알림 한 줄을 띄운다.
         * @param title 다듬은 제목 (비지 않음)
         * @param text  다듬은 글 (빈 글이면 제목만)
         * @param group 묶음 이름. 없으면 null
         * @param icon  보낸 쪽이 붙인 그림. 없으면 null
         * @param tap   누르면 앱을 여는 대신 우분투에서 돌릴 명령. 없으면 null
         * @return 이 알림의 번호 (1 이상). 거둘 때 쓴다
         */
        int show(String title, String text, String group, Picture icon, String tap);
        /**
         * 묶음 줄 하나를 고쳐 쓴다: 쏟아지는 동안 소리 없이.
         * @param count 이 창에서 묶인 수 (1 이상)
         * @param title 마지막 알림의 제목
         */
        void fold(int count, String title);
    }

    /** 한 번의 결과 */
    public enum Outcome {
        /** 띄웠다 */
        SHOWN,
        /** 묶음 줄에 넣었다 */
        FOLDED,
        /** 폰에서 알림을 꺼 두어 폰 알림은 띄우지 않았다 (사람이 고른 것: 실패가 아니다). 오른쪽 칸에는 넣었다 */
        OFF,
        /** 너무 잦아 받지 않았다 */
        TOO_OFTEN
    }

    /**
     * 알림 하나를 보낸 결과.
     *
     * @param outcome 결과
     * @param count   {@link Outcome#FOLDED} 면 묶인 수, {@link Outcome#TOO_OFTEN} 이면 다시 보낼 수 있기까지의 초, 그 밖에는 0
     */
    public record Result(Outcome outcome, int count) { }

    /** 받을 수 없는 인자 (빈 제목, 긴 묶음 이름, 쓸 수 없는 그림, 빈 명령이나 긴 명령). 글은 부른 쪽이 고쳐야 할 것 */
    public static final class BadInput extends IllegalArgumentException {
        /** 무엇이 틀렸는지: "title"·"group"·"icon"·"tap" */
        public final String field;
        BadInput(String field) { super(field); this.field = field; }
    }

    /** 오른쪽 칸 줄의 보낸 쪽 이름: 앱은 누가 불렀는지 모르니 모두 한 이름이다. 그래서 같은 묶음 이름을 쓰는 프로그램끼리는 줄을 덮는다 */
    public static final String FROM = "pocketop notify";

    private final Phone phone;
    private final NotifyFlood flood;
    private final SideAlerts side;
    private final LongSupplier wall;

    /**
     * 폰 알림만 (오른쪽 칸 없이).
     * @param phone 폰의 알림
     * @param flood 쏟아짐 막기
     */
    public Notifier(Phone phone, NotifyFlood flood) { this(phone, flood, null, System::currentTimeMillis); }

    /**
     * 알림 보내기를 만든다: 오른쪽 칸과 시계까지 받는 꼴.
     *
     * @param phone 폰의 알림
     * @param flood 쏟아짐 막기 (앱에 하나: 명령 표를 다시 만들어도 센 것이 남게 부른 쪽이 쥔다)
     * @param side  폰 화면 오른쪽 칸의 알림 목록 (앱에 하나, {@link io.github.gjaku1031.pocketop.notify.SideAlerts#get}). null 이면 넣지 않는다
     * @param wall  벽시계 (ms): 줄의 '몇 분 전'
     */
    public Notifier(Phone phone, NotifyFlood flood, SideAlerts side, LongSupplier wall) {
        this.phone = phone;
        this.flood = flood;
        this.side = side;
        this.wall = wall;
    }

    /**
     * 알림 하나를 보낸다 ({@code pocketop notify}). 글은 다듬고 상한에서 자르며, 쏟아지면 묶거나 거절한다.
     *
     * @param title 제목 (꼭 줌)
     * @param text  글. 없으면 null
     * @param group 묶음 이름. 없으면 null
     * @param icon  붙일 그림: PNG 내용의 base64 ({@link Picture#png} 의 한도까지). 없으면 null
     * @param tap   누르면 우분투에서 돌릴 셸 명령 ({@link Favourite#command} 의 한도까지). 없으면 null. 글은 로그에 남기지 않는다
     * @return 결과. 꺼 둔 폰도 쏟아짐 셈에 든다 (오른쪽 칸에는 쌓이므로)
     * @throws BadInput 제목이 비었거나 묶음 이름이 {@link #GROUP} 자를 넘거나 그림·명령을 쓸 수 없음 (그것만 빼고 알리지 않는다)
     */
    public Result post(String title, String text, String group, String icon, String tap) {
        String t = clean(title, TITLE, false);
        if (t.isEmpty()) throw new BadInput("title");
        String g = group == null ? "" : clean(group, Integer.MAX_VALUE, false);
        if (g.codePointCount(0, g.length()) > GROUP) throw new BadInput("group");
        String body = text == null ? "" : clean(text, TEXT, true);
        byte[] png = icon == null ? null : Picture.png(icon);
        Picture picture = png == null ? null : phone.decode(png);
        if (icon != null && picture == null) throw new BadInput("icon");
        String run = tap == null ? null : Favourite.command(tap);
        if (tap != null && run == null) throw new BadInput("tap");
        // 쏟아짐 막기는 폰 알림과 오른쪽 칸이 함께 탄다. 오른쪽 칸은 앱 안의 목록이라 폰의 알림 채널을 꺼 두어도 쌓인다 (리뷰 권고)
        NotifyFlood.Decision d = flood.next();
        if (d == NotifyFlood.Decision.REFUSE) return new Result(Outcome.TOO_OFTEN, flood.waitSeconds());
        boolean on = phone.enabled();
        int shown = on && d == NotifyFlood.Decision.SHOW ? phone.show(t, body, g.isEmpty() ? null : g, picture, run) : 0;
        toSide(t, body, g, picture, run, shown);
        if (!on) return new Result(Outcome.OFF, 0);
        if (shown != 0) return new Result(Outcome.SHOWN, 0);
        int n = flood.folded();
        phone.fold(n, t);
        return new Result(Outcome.FOLDED, n);
    }

    /** 오른쪽 칸에 한 줄. 같은 묶음은 한 줄로 덮인다 ({@link SideAlerts#add}). 그림은 그릴 크기로 줄여 준다: 목록은 메모리에 남는다 */
    private void toSide(String title, String text, String group, Picture icon, String tap, int shown) {
        if (side != null) side.add(new SideAlerts.Alert(FROM, group.isEmpty() ? null : group, title, text, icon == null ? null : icon.fit(SideAlerts.ICON), tap, shown), wall.getAsLong());
    }

    /**
     * 제어 문자를 지우고(글이면 줄바꿈은 남김) 앞뒤 빈칸을 걷고, max 글자를 넘으면 잘라 … 을 단다.
     * @param s     받은 글 (null 이 아니다)
     * @param max   글자(코드 포인트) 상한
     * @param lines 줄바꿈을 남길지
     * @return 다듬은 글
     */
    static String clean(String s, int max, boolean lines) {
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(c -> {
            if (c == '\n' && lines) sb.append('\n');
            else if (c == '\t' || c == '\n' || c == '\r') sb.append(' ');
            else if (!Character.isISOControl(c) && Character.getType(c) != Character.FORMAT) sb.appendCodePoint(c);
        });
        String out = sb.toString().trim();
        if (out.codePointCount(0, out.length()) <= max) return out;
        return out.substring(0, out.offsetByCodePoints(0, max - 1)) + "…";
    }
}
