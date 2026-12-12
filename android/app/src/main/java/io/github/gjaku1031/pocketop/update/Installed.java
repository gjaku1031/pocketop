package io.github.gjaku1031.pocketop.update;

/** 깔린 Deck 한 벌: versionCode 와 개발 빌드인지 (바꾸지 않는 값) */
final class Installed {
    final int versionCode;
    /**
     * Deck 자신이 아닌 쪽(adb·셸 등)이 깔았음 (#109). 메인이 시험용 브랜치 빌드를 deploy.sh 로 깔면
     * versionCode 가 main 릴리스보다 낮아 늘 "새 버전" 이 떠, 타일이 눌려 시험 빌드가 덮인 적이 있다.
     */
    final boolean devBuild;

    Installed(int versionCode, boolean devBuild) {
        this.versionCode = versionCode;
        this.devBuild = devBuild;
    }

    /**
     * @param installingPackage {@code getInstallSourceInfo().getInstallingPackageName()} (adb 면 null)
     * @param self Deck 의 패키지 이름. 자체 업데이트는 Deck 의 설치 세션이라 설치 주체가 Deck 자신이 된다
     */
    static Installed of(int versionCode, String installingPackage, String self) {
        return new Installed(versionCode, !self.equals(installingPackage));
    }
}
