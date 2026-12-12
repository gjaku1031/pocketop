package io.github.gjaku1031.pocketop.catalog;

import android.content.Context;

import io.github.gjaku1031.pocketop.update.GitHubHttp;
import io.github.gjaku1031.pocketop.update.GitHubReleases;
import io.github.gjaku1031.pocketop.update.SavedToken;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/**
 * 운영의 {@link Catalog} 와 {@link BundleFetch} (프로세스마다 하나, 메인 프로세스에서만). 둘 다 파일과 망을 쓰므로 뒷 스레드에서 부른다.
 * 캐시와 받은 묶음은 {@code files/catalog/} 에 둔다. 다시 받을 수 있는 것이라 백업에는 넣지 않는다 (guest/BackupEntries 는 담는 목록이다).
 */
public final class Catalogs {
    private static Catalog catalog;
    private static BundleFetch bundles;

    private Catalogs() { }

    public static synchronized Catalog catalog(Context c) {
        if (catalog == null) catalog = new Catalog(source(c), new CatalogCache(new File(dir(c), "lists")), IndexKeys.OFFICIAL, System::currentTimeMillis);
        return catalog;
    }

    public static synchronized BundleFetch bundles(Context c) {
        if (bundles == null) bundles = new BundleFetch(source(c), new File(dir(c), "bundles"));
        return bundles;
    }

    private static File dir(Context c) { return new File(c.getFilesDir(), "catalog"); }

    /** 토큰은 물을 때마다 새로 읽는다: 앱이 켜진 채 바꿔 넣을 수 있다 */
    private static CatalogSource source(Context c) {
        Context app = c.getApplicationContext();
        Repository home = Repository.of(GitHubReleases.HOME);
        return new CatalogSource() {
            private GitHubCatalog now() { return new GitHubCatalog(GitHubHttp.API, home, SavedToken.read(app)); }
            @Override public String head() throws IOException { return now().head(); }
            @Override public byte[] file(String commit, String name) throws IOException { return now().file(commit, name); }
            @Override public InputStream archive(Repository r, String commit) throws IOException { return now().archive(r, commit); }
        };
    }
}
