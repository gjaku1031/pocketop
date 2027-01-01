package io.github.gjaku1031.pocketop.memory;

/** 메모리 정리가 판에서 묻는 것. 꽂지 않은 판은 {@link #NONE} 이다: 폰의 기준선만 보고 스스로 정리한다 */
public interface MemoryHost {
    /** 아무것도 바라지 않는 판 */
    MemoryHost NONE = new MemoryHost() {
        @Override public long spareMb() { return 0; }
        @Override public boolean clearing() { return false; }
    };

    /**
     * 지금 폰에 남아 있어야 하는 메모리. 폰의 기준선보다 크면 이것이 기준선이 된다. 1분마다 묻는다: 막히지 않는다.
     *
     * @return MB. 바라는 것이 없으면 0
     */
    long spareMb();

    /**
     * 뒤 앱을 끄는 일을 다른 기능이 지금 하고 있는지. 그러면 모자라도 정리하지 않는다: 같은 앱을 둘이 끄면 헛일이고, 그 기능이 남기기로 한 앱까지 죽는다.
     *
     * @return 하고 있으면 true
     */
    boolean clearing();
}
