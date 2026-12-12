package io.github.gjaku1031.pocketop.shellinput;

import java.util.BitSet;

/**
 * 장치에서 지금 눌린 키 (커널이 아는 것)를 {@code getevent -p <장치>} 의 글에서 읽는다 (ADR-0035 결정 5).
 * <p>
 * 왜 다른 프로그램의 글인가: 눌린 키는 {@code EVIOCGKEY} 로 묻는데 답이 96바이트 버퍼다. 자바({@code Os.ioctlInt})는 정수 하나의
 * 주소만 넘길 수 있어 앞의 32개 키밖에 못 받는다. toolbox 의 getevent 는 같은 ioctl 을 부르고 눌린 키의 번호 뒤에 {@code *} 를 붙인다.
 * 안드로이드 클래스를 쓰지 않는다.
 */
final class KeySnapshot {
    private KeySnapshot() { }

    /**
     * {@code getevent -p} 의 글에서 눌린 키들. KEY 줄이 없는 장치는 빈 것. 글이 이 모양이 아니면 null (모른다)
     * <pre>
     *   events:
     *     KEY (0001): 0001  0002* 0003  …
     *                 0010  0011  …
     *     REL (0002): 0000  0001
     * </pre>
     */
    static BitSet parse(String text) {
        if (!text.contains("events:")) return null;
        BitSet down = new BitSet();
        boolean inKeys = false;
        for (String line : text.split("\n")) {
            int label = line.indexOf("):");
            if (label >= 0) {
                inKeys = line.contains("KEY (0001):");
                line = line.substring(label + 2);
            } else if (!inKeys || !line.startsWith("  ")) {
                inKeys = false;
                continue;
            }
            if (!inKeys) continue;
            for (String word : line.trim().split("\\s+")) {
                if (!word.endsWith("*")) continue;
                try { down.set(Integer.parseInt(word.substring(0, word.length() - 1), 16)); } catch (NumberFormatException e) { return null; }
            }
        }
        return down;
    }
}
