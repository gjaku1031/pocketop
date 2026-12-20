package io.github.gjaku1031.pocketop.screen.settings;

/**
 * ⓘ 말풍선의 자리 ({@link InfoBubble}): 화면(설정 칸) 밖으로 나가지 않게, ⓘ 의 위·아래 가운데 빈 쪽에 둔다.
 * 값은 모두 px 이고 칸의 왼쪽 위가 0 이다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 *
 * @param x      풍선의 왼쪽
 * @param y      풍선의 위 (꼬리는 뺀 몸통)
 * @param height 풍선 몸통의 높이: 빈 곳보다 길면 줄여 안에서 굴린다
 * @param below  ⓘ 아래에 둔다 (꼬리가 위를 가리킨다)
 * @param tailX  꼬리 가운데의 x
 */
public record BubblePlace(int x, int y, int height, boolean below, int tailX) {
    /**
     * 자리를 정한다.
     *
     * @param areaW   칸의 너비
     * @param areaH   칸의 높이
     * @param anchorL ⓘ 의 왼쪽
     * @param anchorT ⓘ 의 위
     * @param anchorR ⓘ 의 오른쪽
     * @param anchorB ⓘ 의 아래
     * @param w       풍선의 너비 (이미 칸에 맞게 줄인 것)
     * @param h       풍선이 바라는 높이
     * @param tail    꼬리의 높이
     * @param margin  칸 가장자리와 띄울 거리
     * @return 풍선의 자리
     */
    public static BubblePlace of(int areaW, int areaH, int anchorL, int anchorT, int anchorR, int anchorB, int w, int h, int tail, int margin) {
        int spaceBelow = areaH - anchorB - tail - margin, spaceAbove = anchorT - tail - margin;
        boolean below = spaceBelow >= h || spaceBelow >= spaceAbove;
        int height = Math.max(0, Math.min(h, below ? spaceBelow : spaceAbove));
        int y = below ? anchorB + tail : anchorT - tail - height;
        int cx = (anchorL + anchorR) / 2;
        // ⓘ 는 줄의 오른쪽 끝에 있다: 풍선의 오른쪽을 ⓘ 조금 너머에 맞추고 칸 안으로 당긴다
        int x = Math.max(margin, Math.min(areaW - margin - w, cx + tail * 2 - w));
        int tailX = Math.max(x + tail * 2, Math.min(x + w - tail * 2, cx));
        return new BubblePlace(x, y, height, below, tailX);
    }
}
