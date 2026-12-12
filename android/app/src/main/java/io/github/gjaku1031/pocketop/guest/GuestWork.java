package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 우분투를 통째로 만지는 일의 자리 하나 (#17). 설치 쪽({@link GuestInstall})과 백업 쪽({@link BackupRunner})이 시작할 때 잡는다:
 * 백업이 읽는 동안 rootfs 를 갈아 끼우거나, 까는 동안 복원이 바꿔 넣지 않게. 앱에서는 프로세스에 하나({@link #PROCESS}), 시험은 새로 만든다
 */
public final class GuestWork {
    public static final GuestWork PROCESS = new GuestWork();

    /** 잡은 일의 이름 (글 번호). 빈 자리는 null. 언어가 바뀌어도 맞게 글로 쥐지 않는다 */
    private final AtomicReference<Integer> held = new AtomicReference<>();

    private final List<Runnable> observers = new CopyOnWriteArrayList<>();

    /** 잡는다. 다른 일이 쥐고 있으면 false */
    boolean take(int name) {
        if (!held.compareAndSet(null, name)) return false;
        for (Runnable r : observers) r.run();
        return true;
    }

    void free() {
        held.set(null);
        for (Runnable r : observers) r.run();
    }

    /** 일이 시작되고 끝날 때. 아무 스레드에서나 불린다 */
    public void addObserver(Runnable r) { observers.add(r); }

    /** 지금 하는 일의 이름. 없으면 null */
    public String now() {
        Integer n = held.get();
        return n == null ? null : Texts.get(n);
    }
}
