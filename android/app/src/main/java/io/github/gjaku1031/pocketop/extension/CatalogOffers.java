package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;

import java.io.IOException;
import java.io.InputStream;

/**
 * 사람이 목록에서 고른 확장 하나와, 그것의 의존을 찾는 길 (규격 3.4 "어디서 찾나"). 고를 때 본 목록에서만 찾는다: 까는 동안 새 목록이 와도 섞이지 않는다.
 */
public final class CatalogOffers implements Extensions.Source {
    /** 항목의 저장소를 고정한 커밋에서 묶은 tar.gz ({@link Catalog#archive}). 연 쪽이 닫는다 */
    public interface Repositories { InputStream archive(ExtensionEntry e) throws IOException; }

    private final Catalog.View view;
    private final ExtensionEntry root;
    private final Repositories repositories;

    /** @param root view 의 항목. 다른 목록의 것이면 던진다: 옛 목록의 항목을 쥐고 있던 화면이 그새 내린 확장을 깔지 못하게 */
    public CatalogOffers(Catalog.View view, ExtensionEntry root, Repositories repositories) {
        if (!view.official().contains(root) && !view.community().contains(root)) throw new IllegalArgumentException("이 목록의 항목이 아님: " + root);
        this.view = view;
        this.root = root;
        this.repositories = repositories;
    }

    Offer root() { return offer(root); }

    private Offer offer(ExtensionEntry e) { return Offer.listed(e, () -> repositories.archive(e)); }

    @Override public Offer find(String id, Origin from) {
        ExtensionEntry e = entry(id, from.kind() == Origin.Kind.REPOSITORY);
        return e == null ? null : offer(e);
    }

    /** 사람이 고른 것이 바로 기대는 그 확장을 목록에서 찾을 수 있나 */
    boolean has(String id) { return entry(id, true) != null; }

    /** @param outside 목록 밖의 확장이 바란다 */
    private ExtensionEntry entry(String id, boolean outside) {
        for (ExtensionEntry e : view.official()) if (e.id.equals(id)) return e;
        // 목록 밖의 것은 사람이 고른 것과 같은 저장소의 같은 커밋에 있을 때만. 공식 확장이 바라는 것은 공식 목록에만 있어야 한다
        if (outside && !root.official)
            for (ExtensionEntry e : view.community())
                if (e.id.equals(id) && e.repository.equals(root.repository) && e.commit.equals(root.commit)) return e;
        return null;
    }
}
