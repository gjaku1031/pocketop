package io.github.gjaku1031.pocketop.report;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 보고를 만들 때 이 폰이 아는 이름(화면, 소리 장치, 입력 장치, 블루투스, PC, 머신)을 모아 {@link Redactor} 로 만든다 (#23, ADR-0047).
 * 로그에 두르지 않고 적은 이름이 있어도 여기서 지워진다. 자리 하나라도 읽지 못하면 다 거르지 못한 것이고({@link Redactor#complete}),
 * 보고는 로그를 빼고 만든다. 던지지 않고 {@link #WAIT_MS} 넘게 기다리지도 않는다: 안드로이드의 서비스가 답하지 않을 수 있다.
 * 안드로이드의 장치 API 를 쓰지 않는다 (단위 시험). 이 폰의 자리들은 {@link AndroidNames}.
 */
final class KnownNames {
    static final long WAIT_MS = 5_000;

    /** 이름이 나오는 자리 하나. 이름이 없으면 더하지 않고, 있는지를 알 수 없으면 던진다 */
    interface Source { void addTo(Collection<String> names) throws Exception; }

    private KnownNames() { }

    /** @param sources 로그에 적을 자리의 말 → 자리 */
    static Redactor redactor(@NotShown("로그의 자리 이름") Map<String, Source> sources, long waitMs) {
        List<String> names = Collections.synchronizedList(new ArrayList<>()), failed = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            for (Map.Entry<String, Source> s : sources.entrySet()) {
                try {
                    s.getValue().addTo(names);
                } catch (Throwable e) {   // 여기서 새면 앱이 죽는다: 보고를 만들다 죽으면 안 된다
                    Log.w(AndroidReport.TAG, "기기 이름을 읽지 못함: " + s.getKey(), e);
                    failed.add(s.getKey());
                }
            }
            done.countDown();
        }, "pocketop-names");
        t.setDaemon(true);
        t.start();
        boolean all = false;
        try {
            all = done.await(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        // 늦은 자리가 아직 더하고 있을 수 있다: 한 번에 베낀다
        List<String> why = List.of(failed.toArray(new String[0]));
        if (!all || !why.isEmpty()) Log.w(AndroidReport.TAG, "기기 이름을 다 모으지 못함: 보고에서 로그를 뺀다 — " + (all ? "" : waitMs + "ms 안에 끝나지 않음 ") + "실패한 자리 " + why);
        return new Redactor(Arrays.asList(names.toArray(new String[0])), all && why.isEmpty());
    }
}
