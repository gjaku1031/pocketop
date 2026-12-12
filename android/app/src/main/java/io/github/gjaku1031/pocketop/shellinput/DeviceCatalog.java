package io.github.gjaku1031.pocketop.shellinput;

import java.util.Set;

/**
 * 장치 목록을 아껴 읽는다 (ADR-0037 결정 3). {@code dumpsys input} 은 system_server 를 깨우고 수십 ms 가 걸려 틱마다 돌릴 수 없다.
 * 그래서 {@code /dev/input} 의 모습(노드 이름과 만든 때)이 그대로인 동안은 지난번에 읽은 것을 쓴다.
 * <p>
 * 모습이 바뀌면 다시 읽고, 그 뒤 {@link #SETTLE_NS} 동안은 볼 때마다 다시 읽는다: 막 꽂힌 장치는 노드가 먼저 생기고 안드로이드의 목록에는
 * 조금 뒤에 오른다. 같은 이름의 노드에 다른 장치가 와도 만든 때가 달라 다시 읽는다 (옛 장치의 신원으로 새 장치를 열지 않는다).
 * 안드로이드 클래스를 쓰지 않는다.
 */
final class DeviceCatalog {
    static final long SETTLE_NS = 3_000_000_000L;

    /** 폰에서 읽는 것 */
    interface Source {
        /** {@code /dev/input} 의 event 노드들. 못 읽으면 null */
        Set<String> nodes();
        /** 그 노드가 만들어진 때 (같은 이름에 다른 장치가 왔는지 가린다) */
        long created(String node);
        /** {@code dumpsys input} 의 글 (장치 목록까지). 못 읽으면 null */
        String dump();
    }

    private final Source source;
    private String seen;
    private long settleUntil;
    private ExternalDevices.Scan last;

    DeviceCatalog(Source source) { this.source = source; }

    ExternalDevices.Scan scan(long now) {
        Set<String> nodes = source.nodes();
        if (nodes == null) {
            seen = null;
            last = null;
            return new ExternalDevices.Scan(java.util.List.of(), false);
        }
        StringBuilder shape = new StringBuilder();
        for (String node : new java.util.TreeSet<>(nodes)) shape.append(node).append('@').append(source.created(node)).append(' ');
        if (!shape.toString().equals(seen)) {
            seen = shape.toString();
            settleUntil = now + SETTLE_NS;
            last = null;
        }
        // 읽지 못한 것은 간직하지 않는다: 다음에 다시 읽어 본다
        if (last == null || !last.readable() || now - settleUntil < 0) last = ExternalDevices.scan(source.dump(), nodes);
        return last;
    }
}
