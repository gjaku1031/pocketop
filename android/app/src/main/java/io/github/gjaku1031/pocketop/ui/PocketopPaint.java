package io.github.gjaku1031.pocketop.ui;

/**
 * 글을 재는 붓 (#421, #443): 데스크탑 위 막대의 칩과 칩 아래 창(모니터링·사용량)을 그리는 코드가 글 너비·글꼴 높이를 묻는 곳.
 * 그리기는 그리기 목록 {@link PaintOps} 하나가 받는다 (게스트 위 막대 위젯 io.github.gjaku1031.pocketop.bar 가 그대로 따라 그린다, {@link DesktopBar}).
 * 재는 쪽은 둘이다: 기기는 {@link CanvasPaint} (안드로이드 Paint, 위젯과 같은 Pretendard), 시험은 글자 수로 재는 가짜.
 * 옛 모니터 상단 바를 그리던 Canvas 붓은 #412 ② 뒤로 부르는 곳이 없어 #443 에서 지웠다.
 * 좌표는 px, 글은 기준선(base) 자리. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public interface PocketopPaint {
    /** 화면 틀 글꼴 굵기 (Pretendard Regular·Medium·Bold, {@link Theme#UI} …) */
    enum Weight { REGULAR, MEDIUM, BOLD }

    /** 글 너비 (숫자는 고른 폭 tnum) */
    float measure(String s, float size, Weight w);

    /** 글꼴의 ascent (기준선 위, 음수)·descent (기준선 아래, 양수) */
    float ascent(float size, Weight w);
    float descent(float size, Weight w);

    /** 아이콘 글리프의 윤곽: 크기 size 로 그렸을 때의 꼭짓점 {x,y,…} 들, 가운데가 (0,0). 글꼴에 없으면 빈 배열 */
    float[][] icon(String glyph, float size);

    /** 높이 h 칸의 세로 가운데에 놓는 글의 기준선 (옛 모니터 상단 바의 base()) */
    default float middle(float h, float size, Weight w) { return (h - ascent(size, w) - descent(size, w)) / 2f; }

    /**
     * 너비 maxW 안에 들게 자른 글: 넘으면 앞에서 들어가는 만큼 남기고 끝 한 글자를 … 로 (예전 OverlayView 의 breakText 와 같은 규칙)
     */
    default String fit(String s, float maxW, float size, Weight w) {
        if (measure(s, size, w) <= maxW) return s;
        int n = 0;
        while (n < s.length() && measure(s.substring(0, n + 1), size, w) <= maxW) n++;
        return s.substring(0, Math.max(0, n - 1)) + "…";
    }
}
