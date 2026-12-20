package io.github.gjaku1031.pocketop.notice;

import io.github.gjaku1031.pocketop.BuildConfig;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 개발판의 '생체 확인 건너뛰기' (결정 87): 실기 자동 시험이 사람 손 없이 허용까지 가게 한다. 개발자 옵션 화면이 이 값을 켜고 끈다.
 * <ul>
 * <li>정식판에서는 켜 달라고 해도 꺼진 채다.</li>
 * <li>메모리에만 둔다. 앱이 다시 뜨면 꺼지고, 앱 파일을 쓸 수 있는 게스트 프로그램(같은 uid)이 파일로 켜지 못한다.</li>
 * <li>Pocketop 설정({@code PocketopSettings})이 아니다. 그랬다면 명령 pocketop settings set 이 켤 수 있다.</li>
 * <li>개발판의 진단 낱말({@code pocketop "debug notice skip on"}, adb 에서만)로는 켜진다. 입구는 shell 만 가진 DUMP 권한 뒤라 폰의 다른 앱은 켜지 못한다.
 *     그래서 켜진 동안 폰 모달이 그 사실을 보이고, 화면 잠금이 없는 폰은 켜져 있어도 허용하지 못한다.</li>
 * </ul>
 */
public final class UnlockSkip {
    private final boolean devBuild;
    private volatile boolean on;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();

    /**
     * 건너뛰기 스위치를 만든다 (꺼진 채).
     *
     * @param devBuild 개발판인가 (운영은 {@code BuildConfig.DEBUG})
     */
    public UnlockSkip(boolean devBuild) { this.devBuild = devBuild; }

    /**
     * 이 빌드의 스위치 (debug 빌드에서만 켤 수 있다).
     *
     * @return 꺼진 스위치
     */
    public static UnlockSkip ofThisBuild() { return new UnlockSkip(BuildConfig.DEBUG); }

    /**
     * 켜거나 끈다. 개발판이 아니면 켜지 않는다. 바꾼 스레드에서 단 것들을 부른다.
     *
     * @param want 켜려면 참
     * @return 지금 켜졌는지
     */
    public boolean set(boolean want) {
        on = want && devBuild;
        for (Runnable r : observers) r.run();
        return on;
    }

    /**
     * 바뀔 때 부를 것을 단다.
     *
     * @param r 부를 것
     */
    public void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 지금 켜져 있는지 (아무 스레드에서).
     *
     * @return 켜졌으면 참
     */
    public boolean on() { return on; }

    /**
     * 켤 수 있는 판인가. 아니면 설정 화면에 나오지도 않는다
     *
     * @return 개발판이면 참
     */
    public boolean devBuild() { return devBuild; }
}
