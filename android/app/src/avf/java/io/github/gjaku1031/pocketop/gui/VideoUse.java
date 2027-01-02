package io.github.gjaku1031.pocketop.gui;

import java.util.function.Function;

/**
 * 이음 하나가 영상 해독의 프로세스를 쥐고 있는지. 데스크탑을 켤 때마다 그 데스크탑이 쓰는 코덱을 받아, 쓰면 잇고 쓰지 않으면 놓는다: 세션이 뜨지
 * 못한 채 설정을 끄면 같은 이음에서 해독을 쓰지 않는 데스크탑이 뜬다. 안드로이드를 부르지 않는다 (단위 시험). 주인 스레드만 만진다
 */
final class VideoUse {
    /** 이어 둔 것 */
    interface Held {
        void close();
    }

    private final Function<String, Held> open;
    /** 이어 둔 것과 그때의 코덱. 없으면 null */
    private Held held;
    private String with;

    /** @param open 그 코덱으로 잇는다 */
    VideoUse(Function<String, Held> open) { this.open = open; }

    /**
     * 켜려는 데스크탑이 이것을 쓴다.
     *
     * @param codecs 코덱 (사이를 띄운 글). 쓰지 않으면 빈 글, 우분투가 답하지 못해 모르면 null: 이미 떠 있는 데스크탑이 쓰고 있을 수 있어 그대로 둔다
     */
    void settle(String codecs) {
        if (codecs == null || codecs.equals(with)) return;
        close();
        if (codecs.isEmpty()) return;
        held = open.apply(codecs);
        with = codecs;
    }

    /** 놓는다. 쥔 것이 없으면 아무 일도 없다 */
    void close() {
        if (held != null) held.close();
        held = null;
        with = null;
    }
}
