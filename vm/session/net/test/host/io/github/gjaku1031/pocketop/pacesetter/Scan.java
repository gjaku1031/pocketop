package io.github.gjaku1031.pocketop.pacesetter;

import java.util.List;

/** 앱이 폰의 무선 디버깅을 훑는 것 ({@link LocalAdbd}) */
public final class Scan {
    private Scan() { }

    public static List<Integer> now() { return LocalAdbd.scan(LocalAdbd.DEFAULT_RANGE); }
}
