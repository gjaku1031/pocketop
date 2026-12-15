package io.github.gjaku1031.pocketop.update;

/** 깔린 Pocketop 한 벌: versionCode 와 개발 빌드인지 (바꾸지 않는 값) */
final class Installed {
    final int versionCode;
    /**
     * 폰에서 시험하는 debug 종류 (#109, #28). 시험할 브랜치 빌드는 나온 개발판보다 번호가 낮아 늘 "새 버전" 이 뜨고,
     * 그것을 눌러 시험 빌드가 덮인 적이 있다. 누가 깔았는지로는 가르지 않는다: GitHub 에서 받아 깐 정식판도 남이 깐 것이다.
     */
    final boolean devBuild;

    Installed(int versionCode, boolean devBuild) {
        this.versionCode = versionCode;
        this.devBuild = devBuild;
    }
}
