package io.github.gjaku1031.pocketop.screen.phone;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.text.Texts;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 폰 화면이 보일 Pocketop 알림 (#16): 알림 타일의 부제와 지난 알림 페이지의 줄. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 * @param waiting 답을 기다리는 요청 수
 * @param unread  안 읽은 지난 알림 수
 * @param past    새 것이 앞
 */
record NoticeBoard(int waiting, int unread, List<Notices.Past> past) {
    static final NoticeBoard NONE = new NoticeBoard(0, 0, List.of());

    static NoticeBoard of(Notices n) { return new NoticeBoard(n.waiting().size(), n.unread(), n.past()); }

    /** 지난 알림 한 줄: 제목, 결과와 때, 지울 때 건넬 것 */
    record Row(String title, String sub, Notices.Past past) { }

    String tileSub() {
        if (waiting > 0) return Texts.get(R.string.home_notices_waiting, waiting);
        return unread > 0 ? Texts.get(R.string.home_notices_unread, unread) : Texts.get(R.string.home_notices_none);
    }

    /** 알림 타일의 배지: 기다리는 요청과 안 읽은 알림을 더한 수. 없으면 null */
    String badge() {
        int n = waiting + unread;
        return n == 0 ? null : n > 99 ? "99+" : String.valueOf(n);
    }

    List<Row> rows() {
        DateFormat f = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Texts.locale());
        List<Row> out = new ArrayList<>();
        for (Notices.Past p : past) out.add(new Row(p.title(), Texts.get(p.outcome().label) + " · " + f.format(new Date(p.at())), p));
        return out;
    }
}
