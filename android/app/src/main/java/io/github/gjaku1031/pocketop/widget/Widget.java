package io.github.gjaku1031.pocketop.widget;

/**
 * 폰 화면의 위젯 하나: 어느 자리에 어떤 모양으로 무슨 값을 보이는가. 모두 앱의 것이다 ({@link BuiltinWidgets}).
 *
 * @param id     {@code pocketop/…}
 * @param label  모양 옆에 붙는 이름 (기기 언어). 없으면 null
 * @param source 값을 내는 앱의 원천 이름 ({@link BuiltinWidgets#CLOCK} 등). 앱이 모르는 이름이면 "—" 로 보인다
 */
public record Widget(String id, Slot slot, Shape shape, String label, String source) {
    /** 앱이 그리는 자리 */
    public enum Slot {
        /** 폰 화면 오른쪽 칸 */
        PHONE_SIDE,
        /** 폰 화면 머리줄의 오른쪽 끝 */
        PHONE_TOP
    }

    /** 위젯이 내는 값의 모양: 그리는 쪽({@code ui} 의 위젯 뷰)이 이것으로 그릴 꼴을 고른다. */
    public enum Shape {
        TEXT,
        /** 한 줄에 막대 여럿 */
        BARS,
        /** 여러 줄 */
        LIST,
        /** 배터리 그림 안에 숫자 */
        BATTERY
    }
}
