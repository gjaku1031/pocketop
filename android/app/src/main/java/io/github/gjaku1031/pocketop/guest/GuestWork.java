package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 우분투를 통째로 만지는 일의 자리 하나. 설치 쪽({@link GuestInstall})과 백업 쪽({@link BackupRunner})이 시작할 때 잡는다:
 * 백업이 읽는 동안 rootfs 를 갈아 끼우거나, 까는 동안 복원이 바꿔 넣지 않게. 앱에서는 프로세스에 하나({@link #PROCESS}), 시험은 새로 만든다
 */
public final class GuestWork {
    public static final GuestWork PROCESS = new GuestWork();

    /** 잡은 일의 이름 (글 번호). 빈 자리는 null. 언어가 바뀌어도 맞게 글로 쥐지 않는다 */
    private final AtomicReference<Integer> held = new AtomicReference<>();

    /**
     * 마지막 일이 안 된 까닭
     * @param title 일의 이름
     * @param why   안 된 까닭 (사용자 글)
     */
    public record Failure(String title, String why) { }

    private volatile Failure failed;

    private final List<Runnable> observers = new CopyOnWriteArrayList<>();

    /**
     * 자리를 잡는다. 잡으면 지난 실패를 지우고 듣는 쪽에 알린다.
     *
     * @param name 일의 이름 (글 번호, R.string)
     * @return 잡았으면 true. 다른 일이 쥐고 있으면 false
     */
    public boolean take(int name) {
        if (!held.compareAndSet(null, name)) return false;
        failed = null;
        for (Runnable r : observers) r.run();
        return true;
    }

    /** 자리를 비우고 듣는 쪽에 알린다. 잡은 쪽이 일을 마치면(실패해도) 부른다 */
    public void free() {
        held.set(null);
        for (Runnable r : observers) r.run();
    }

    /**
     * 일이 안 됐다. 자리를 비우기 전에 부른다: 듣는 쪽이 {@link #free} 에서 함께 읽는다.
     *
     * @param title 일의 이름 (사용자 글)
     * @param why   안 된 까닭 (사용자 글)
     */
    public void fail(String title, String why) { failed = new Failure(title, why); }

    /**
     * 설치든 백업이든 마지막 일이 안 된 까닭. 다음 일이 시작되면 없어진다.
     *
     * @return 까닭. 됐거나 한 적이 없으면 null
     */
    public Failure failed() { return failed; }

    /**
     * 일이 시작되고 끝날 때 부를 것을 단다.
     *
     * @param r 아무 스레드에서나 불린다
     */
    public void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것과 같은 객체
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 지금 하는 일의 이름 (앱의 언어).
     *
     * @return 이름. 빈 자리면 null
     */
    public String now() {
        Integer n = held.get();
        return n == null ? null : Texts.get(n);
    }
}
