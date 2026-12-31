package io.github.gjaku1031.pocketop.update;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.util.Log;

import java.io.File;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * {@link ReleaseSource} 의 운영 adapter: 릴리스는 {@link GitHubReleases}(공개 저장소, 인증 없이), APK 는 {@link ApkCache}.
 * Context 는 들지 않는다 (Updater 가 static 싱글턴이라).
 */
final class GitHubSource implements ReleaseSource {
    /** 이어 쓸 수 있는 가장 옛 디스크의 꼴. avf 판의 매니페스트에만 있다 */
    static final String OLDEST_DISK = "io.github.gjaku1031.pocketop.OLDEST_DISK";

    private final Supplier<Channel> channel;
    private final PackageManager pm;
    private final String pkg;
    private final ApkCache apks;

    /**
     * 만든다.
     *
     * @param channel 지금 고른 채널 (뒷 스레드에서 읽는다)
     * @param pm      받은 APK 의 번호·서명을 읽을 곳
     * @param pkg     이 앱의 패키지 이름
     * @param apks    받은 APK 를 둘 곳
     */
    GitHubSource(Supplier<Channel> channel, PackageManager pm, String pkg, ApkCache apks) {
        this.channel = channel;
        this.pm = pm;
        this.pkg = pkg;
        this.apks = apks;
    }

    @Override public Release latest() throws Exception { return GitHubReleases.latest(channel.get()); }

    @Override public void fetchApk(Release r, GitHubReleases.Progress progress) throws Exception {
        File f = apks.file(r);
        try {
            apks.clear();
            if (!apks.dir.isDirectory() && !apks.dir.mkdirs()) throw new UpdateFailure(UpdateFailure.Reason.STORAGE, "캐시 폴더를 못 만듦");
            GitHubReleases.download(r, f, progress);
            verify(f, r);
            Log.i(Updater.TAG, "받음 " + f.getName() + " " + f.length() + "B");
        } catch (Exception e) {
            if (!f.delete()) Log.d(Updater.TAG, "지울 APK 없음");
            throw e;
        }
    }

    @Override public boolean hasApk(Release r) { return apks.file(r).isFile(); }
    @Override public void clearApks() { apks.clear(); }

    /**
     * 받은 APK 가 이 앱의 그 번호이고 같은 키로 서명됐는지. 서명이 다르면 설치해도 실패하므로 미리 알린다.
     * 이어 쓸 수 있는 디스크의 꼴도 릴리스에 적힌 것과 같아야 한다: 적힌 것으로 사람에게 물었다
     */
    private void verify(File f, Release r) throws UpdateFailure {
        PackageInfo got = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_META_DATA);
        if (got == null) throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "받은 APK 를 읽지 못함");
        if (!pkg.equals(got.packageName)) throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "다른 앱의 APK: " + got.packageName);
        if (got.getLongVersionCode() != r.versionCode)
            throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "APK 번호 " + got.getLongVersionCode() + " ≠ 릴리스 " + r.versionCode);
        int disk = got.applicationInfo == null || got.applicationInfo.metaData == null ? 0 : got.applicationInfo.metaData.getInt(OLDEST_DISK);
        if (disk != r.oldestDisk) throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "APK 가 이어 쓰는 디스크의 꼴 " + disk + " ≠ 릴리스 " + r.oldestDisk);
        try {
            PackageInfo me = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
            if (got.signingInfo == null || !signers(got).equals(signers(me)))
                throw new UpdateFailure(UpdateFailure.Reason.SIGNATURE_MISMATCH, "받은 APK 의 서명이 깔린 Pocketop 과 다름");
        } catch (PackageManager.NameNotFoundException e) {
            throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "깔린 Pocketop 정보를 못 읽음");
        }
    }

    private static Set<Signature> signers(PackageInfo p) { return new HashSet<>(Arrays.asList(p.signingInfo.getApkContentsSigners())); }
}
