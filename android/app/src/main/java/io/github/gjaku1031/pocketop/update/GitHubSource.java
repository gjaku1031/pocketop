package io.github.gjaku1031.pocketop.update;

import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/**
 * {@link ReleaseSource} 의 운영 adapter: 토큰은 {@link UpdateToken}(Keystore), 릴리스는 {@link GitHubReleases},
 * APK 는 {@link ApkCache}. Context 는 들지 않는다 (Updater 가 static 싱글턴이라).
 * 토큰이 없거나 풀리지 않으면 토큰 없이 묻는다 (공개 저장소, #231). 비공개 저장소면 그때 NO_TOKEN 으로 실패한다.
 * 토큰이 있어도 저장소가 공개됐으면 쓰지 않는다: 만료된 토큰을 실으면 공개 저장소도 401 을 준다.
 */
final class GitHubSource implements ReleaseSource {
    private final Supplier<Channel> channel;
    private final UpdateToken token;
    private final PackageManager pm;
    private final String pkg;
    private final ApkCache apks;

    /** @param channel 지금 고른 채널 (뒷 스레드에서 읽는다) */
    GitHubSource(SharedPreferences prefs, Supplier<Channel> channel, PackageManager pm, String pkg, ApkCache apks) {
        this.channel = channel;
        this.token = new UpdateToken(prefs);
        this.pm = pm;
        this.pkg = pkg;
        this.apks = apks;
    }

    @Override public boolean hasToken() { return token.stored(); }
    @Override public void saveToken(String t) throws Exception { token.set(t); }
    @Override public void clearToken() { token.clear(); }
    @Override public boolean tokenUnneeded() { return token.unneeded(); }
    @Override public Instant tokenExpiry() { return token.unneeded() ? null : token.expiry(); }

    @Override public Release latest() throws Exception {
        if (token.stored()) lookWhetherOpen();
        String t = tokenOrNull();
        GitHubReleases gh = new GitHubReleases(t);
        Release r = gh.latest(channel.get());
        if (t != null) token.setExpiry(TokenExpiry.parse(gh.tokenExpiration));
        return r;
    }

    @Override public void fetchApk(Release r, GitHubReleases.Progress progress) throws Exception {
        File f = apks.file(r);
        try {
            String t = tokenOrNull();
            apks.clear();
            if (!apks.dir.isDirectory() && !apks.dir.mkdirs()) throw new UpdateFailure(UpdateFailure.Reason.STORAGE, "캐시 폴더를 못 만듦");
            new GitHubReleases(t).download(r, f, progress);
            verify(f, r);
            Log.i(Updater.TAG, "받음 " + f.getName() + " " + f.length() + "B");
        } catch (Exception e) {
            if (!f.delete()) Log.d(Updater.TAG, "지울 APK 없음");
            throw e;
        }
    }

    @Override public boolean hasApk(Release r) { return apks.file(r).isFile(); }
    @Override public void clearApks() { apks.clear(); }

    /** 토큰이 아직 필요한지 다시 본다. 알 수 없으면 앞에 본 것을 그대로 둔다 */
    private void lookWhetherOpen() throws UpdateFailure {
        try {
            Boolean open = GitHubHttp.isPublic(GitHubHttp.API, GitHubReleases.NAME);
            if (open != null) token.setUnneeded(open);
        } catch (IOException e) {
            throw UpdateFailure.fromIo(e);
        }
    }

    /** 저장된 토큰 (없거나, 풀지 못하거나, 필요 없으면 null: 토큰 없이 묻는다) */
    private String tokenOrNull() { return token.stored() && !token.unneeded() ? token.get() : null; }

    /** 받은 APK 가 이 앱의 그 번호이고 같은 키로 서명됐는지. 서명이 다르면 설치해도 실패하므로 미리 알린다 */
    private void verify(File f, Release r) throws UpdateFailure {
        PackageInfo got = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        if (got == null) throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "받은 APK 를 읽지 못함");
        if (!pkg.equals(got.packageName)) throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "다른 앱의 APK: " + got.packageName);
        if (got.getLongVersionCode() != r.versionCode)
            throw new UpdateFailure(UpdateFailure.Reason.INSTALL_FAILED, "APK 번호 " + got.getLongVersionCode() + " ≠ 릴리스 " + r.versionCode);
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
