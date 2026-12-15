package io.github.gjaku1031.pocketop.catalog;

import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.security.SignatureException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 마켓의 목록 (#37, docs/adr/0042). 공식 목록은 앱에 박은 공개키로 확인된 것만 쓴다. 확인되지 않거나, 이미 본 것보다 옛것이거나,
 * 이 앱이 모르는 꼴이면 버리고 마지막으로 확인된 것을 계속 쓴다. 왜 새것이 아닌지는 {@link View#problem} 에 남는다.
 * 커뮤니티 목록은 서명하지 않는다: 누구나 토픽만 달면 오르는 것이라 서명이 뜻하는 것이 없고, 깔 때마다 "확인 안 됨" 을 보인다 (결정 85).
 */
public final class Catalog {
    static final String TAG = "PocketopCatalog";
    static final String INDEX = "extensions/index.json", SIGNATURE = INDEX + ".minisig", COMMUNITY = "extensions/community.json";
    /** CI 가 서명에 넣는 글. 어느 파일의 서명인지까지 확인한다: 같은 키로 서명한 다른 파일을 목록이라고 내밀 수 없게 */
    private static final Pattern COMMENT = Pattern.compile("timestamp:([0-9]{1,15})\tfile:index\\.json(\t.*)?");

    /** 지금 보일 목록. 바뀌지 않는다 */
    public static final class View {
        /** 확인된 공식 목록. 아직 한 번도 받지 못했으면 null */
        public final ExtensionList official;
        /** 공식이 서명된 때 (초) */
        public final long signedAt;
        /** 마지막으로 확인에 성공한 때 (ms). 없으면 0 */
        public final long checkedAt;
        /** 마지막 {@link Catalog#refresh} 가 새것을 다 쓰지 못한 까닭 (FailureText 로 보인다). 다 썼으면 null */
        public final IOException problem;
        private final ExtensionList communityRaw;
        private final List<ExtensionEntry> added;

        View(ExtensionList official, long signedAt, ExtensionList communityRaw, List<ExtensionEntry> added, long checkedAt, IOException problem) {
            this.official = official;
            this.signedAt = signedAt;
            this.communityRaw = communityRaw;
            this.added = added;
            this.checkedAt = checkedAt;
            this.problem = problem;
        }

        /** 공식 칸 */
        public List<ExtensionEntry> official() { return official == null ? List.of() : official.extensions; }

        /**
         * 커뮤니티 칸. 주소로 더한 것({@link Catalog#add})이 먼저이고, 색인에 있는 같은 id 를 가린다.
         * 공식으로 오른 것과 내린 것은 어디서 왔든 뺀다 (색인은 몇 시간마다 돌지만 공식 목록은 바로 바뀐다)
         */
        public List<ExtensionEntry> community() {
            List<ExtensionEntry> out = new ArrayList<>(added);
            if (communityRaw != null) for (ExtensionEntry e : communityRaw.extensions) if (added.stream().noneMatch(a -> a.id.equals(e.id))) out.add(e);
            if (official != null) out.removeIf(e -> official.find(e.id) != null || official.removed(e.id, e.repository) != null);
            return out;
        }

        /** 공식 목록에 있거나 거기서 내린 id 인가. 어느 저장소의 것인지는 보지 않는다 */
        public boolean reserved(String id) { return official != null && (official.find(id) != null || official.removed(id, null) != null); }

        /**
         * 깔린 확장 하나를 목록에 견준다.
         * @param repository   그것을 받은 저장소. 공식 목록에서 깐 것의 기록에는 저장소가 없다: null 이면 id 만으로 찾는다 (id 는 공식 목록 안에서 하나다)
         * @param fromOfficial 공식 목록에서 깐 것인지 (출처, 규격 3.1 "id")
         */
        public Standing standing(String id, ExtVersion version, Repository repository, boolean fromOfficial) {
            if (official != null) {
                // 다른 저장소의 것을 내리고 같은 id 로 새로 올렸을 수 있다. 저장소를 모르면 지금 올라 있는 쪽이다
                ExtensionList.Removed gone = repository == null && official.find(id) != null ? null : official.removed(id, repository);
                if (gone != null) return new Standing(Standing.Kind.REMOVED, null, gone);
                for (ExtensionEntry e : official.extensions) {
                    if (!e.continues(id, repository)) continue;
                    int c = e.version.compareTo(version);
                    // 낮은 판으로는 가지 않는다. 이름이 바뀐 것은 같은 판이어도 새 이름으로 잇는다
                    return c > 0 || (c == 0 && !e.id.equals(id)) ? new Standing(Standing.Kind.UPDATE, e, null) : Standing.CURRENT;
                }
            }
            if (!fromOfficial) for (ExtensionEntry e : community())
                if (e.continues(id, repository) && e.version.compareTo(version) > 0) return new Standing(Standing.Kind.UPDATE, e, null);
            return Standing.CURRENT;
        }
    }

    /** 깔린 확장과 목록의 사이 */
    public static final class Standing {
        public enum Kind {
            CURRENT,
            /** 더 높은 판이 있다: {@link #next} */
            UPDATE,
            /** 목록에서 내려갔다: 빨간 경고와 제거 버튼, 저절로 지우지는 않는다 (결정 34): {@link #removed} */
            REMOVED
        }

        public static final Standing CURRENT = new Standing(Kind.CURRENT, null, null);

        public final Kind kind;
        public final ExtensionEntry next;
        public final ExtensionList.Removed removed;

        private Standing(Kind kind, ExtensionEntry next, ExtensionList.Removed removed) {
            this.kind = kind;
            this.next = next;
            this.removed = removed;
        }
    }

    /** 확인된 공식 목록과 그 서명의 시각 */
    private static final class Signed {
        final ExtensionList list;
        final long at;
        Signed(ExtensionList list, long at) { this.list = list; this.at = at; }
    }

    private final CatalogSource source;
    private final CatalogCache cache;
    private final List<String> keys;
    private final LongSupplier now;
    private CatalogCache.Stored stored;
    private Signed signed;
    private List<ExtensionEntry> added = List.of();
    private volatile View view;

    /** 캐시를 읽는다 (망은 쓰지 않는다). 파일을 읽으므로 뒷 스레드에서 */
    Catalog(CatalogSource source, CatalogCache cache, List<String> keys, LongSupplier now) {
        this.source = source;
        this.cache = cache;
        this.keys = keys;
        this.now = now;
        try {
            stored = cache.load();
        } catch (IOException e) {
            Log.w(TAG, "캐시를 읽지 못해 버림", e);
            stored = new CatalogCache.Stored();
        }
        ExtensionList community = null;
        try {
            if (stored.index.length > 0) signed = verify(stored.index, stored.signature);
            if (stored.community.length > 0) community = ExtensionList.parse(stored.community, false);
        } catch (CatalogFailure e) {
            // 앱을 올려 키나 꼴이 달라졌거나 파일이 바뀌었다. 다음에 새로 받는다
            Log.w(TAG, "캐시의 목록을 쓰지 않음", e);
            stored.head = "";
        }
        view = view(community, null);
    }

    public View view() { return view; }

    /** 새 목록을 받아 본다 (뒷 스레드). 안 되면 알던 것을 지키고 까닭을 {@link View#problem} 에 적는다 */
    public synchronized View refresh() {
        ExtensionList community = view.communityRaw;
        IOException problem = null;
        try {
            String head = source.head();
            if (!head.equals(stored.head)) {
                byte[] index = source.file(head, INDEX), signature = source.file(head, SIGNATURE);
                CatalogCache.Stored next = new CatalogCache.Stored();
                next.index = stored.index;
                next.signature = stored.signature;
                next.community = stored.community;
                try {
                    signed = accept(index, signature);
                    next.index = index;
                    next.signature = signature;
                } catch (CatalogFailure e) {
                    Log.w(TAG, "새 공식 목록을 쓰지 않음 (" + e.reason + "). 마지막 것을 지킨다", e);
                    problem = e;
                }
                // 커뮤니티 목록의 탈이 공식 목록을 막지 않게 따로 받는다: 거기에는 누구나 오르고, 공식 목록에는 내린 확장의 경고가 있다
                try {
                    byte[] list = source.file(head, COMMUNITY);
                    if (list != null) {
                        community = ExtensionList.parse(list, false);
                        next.community = list;
                    }
                } catch (IOException e) {
                    Log.w(TAG, "새 커뮤니티 목록을 쓰지 않음", e);
                    if (problem == null) problem = e;
                }
                // 다 받아들였을 때만 이 커밋을 봤다고 적는다: 아니면 다음에 다시 받아 본다
                if (problem == null) next.head = head;
                next.checkedAt = stored.checkedAt;
                stored = next;
            }
            if (problem == null) stored.checkedAt = now.getAsLong();
            cache.save(stored);
        } catch (IOException e) {
            Log.w(TAG, "목록을 받지 못함", e);
            if (problem == null) problem = e;
        }
        return view = view(community, problem);
    }

    /** 항목의 저장소를 고정한 커밋에서 통째로 묶은 tar.gz (뒷 스레드에서, 부르는 쪽이 닫는다). 확인되지 않은 것이다: 묶음 해시는 푸는 쪽(extension/Offer)이 견준다 */
    public InputStream archive(ExtensionEntry e) throws IOException { return source.archive(e.repository, e.commit); }

    // ================= 주소로 더하기 (결정 92) =================
    /**
     * 목록 밖 저장소에서 볼 커밋.
     *
     * @param tag 그것을 가리키는 판 번호 꼴의 태그. 없어서 기본 브랜치의 끝이면 null
     */
    public record Pin(String commit, String tag) { }

    /** 판 번호 꼴의 태그 가운데 가장 높은 것, 없으면 기본 브랜치의 끝 (규격 2장). 뒷 스레드에서 */
    public Pin pin(Repository r) throws IOException {
        Map<String, String> tags = source.tags(r);
        String best = null;
        ExtVersion high = null;
        for (String t : tags.keySet()) {
            ExtVersion v = ExtVersion.of(t.startsWith("v") ? t.substring(1) : t);
            int c = v == null ? -1 : high == null ? 1 : v.compareTo(high);
            if (c < 0 || c == 0 && !t.startsWith("v")) continue;   // v1.2.0 과 1.2.0 이 다 있으면 v 붙은 것 (tools/ci/ext-index.py 와 같다)
            best = t;
            high = v;
        }
        return best == null ? new Pin(source.tip(r), null) : new Pin(tags.get(best), best);
    }

    /** 그 저장소를 그 커밋에서 통째로 묶은 tar.gz. {@link #archive(ExtensionEntry)} 처럼 확인되지 않은 것이다 */
    public InputStream archive(Repository r, Pin pin) throws IOException { return source.archive(r, pin.commit()); }

    /** 그 저장소에서 찾은 것을 커뮤니티 칸에 더한다. 전에 더한 것은 갈아 끼운다. 앱이 떠 있는 동안만 있고 캐시에 담지 않는다 */
    public synchronized View add(Repository from, List<ExtensionEntry> entries) {
        List<ExtensionEntry> all = new ArrayList<>(entries);
        for (ExtensionEntry e : added) if (!e.repository.equals(from) && entries.stream().noneMatch(n -> n.id.equals(e.id))) all.add(e);
        added = List.copyOf(all);
        return view = view(view.communityRaw, view.problem);
    }

    /** 주소로 더한 것을 모두 뺀다 */
    public synchronized void forgetAdded() {
        added = List.of();
        view = view(view.communityRaw, view.problem);
    }

    private View view(ExtensionList community, IOException problem) {
        return new View(signed == null ? null : signed.list, signed == null ? 0 : signed.at, community, added, stored.checkedAt, problem);
    }

    private Signed accept(byte[] index, byte[] signature) throws CatalogFailure {
        if (index == null) throw new CatalogFailure(CatalogFailure.Reason.NOT_PUBLISHED, INDEX + " 이(가) 없음");
        if (signature == null) throw new CatalogFailure(CatalogFailure.Reason.SIGNATURE, SIGNATURE + " 이(가) 없음");
        Signed next = verify(index, signature);
        // 옛 목록도 서명은 맞다. 그것을 다시 내밀어 이미 내린 확장이나 고친 구멍을 되살리지 못하게 한다
        if (signed != null && next.at < signed.at)
            throw new CatalogFailure(CatalogFailure.Reason.ROLLED_BACK, "서명한 때 " + next.at + " < 이미 본 것 " + signed.at);
        return next;
    }

    /** 서명을 먼저 본다. 확인되기 전에는 내용을 읽지 않는다 */
    private Signed verify(byte[] index, byte[] signature) throws CatalogFailure {
        String comment;
        try {
            comment = Minisign.verify(index, signature, keys);
        } catch (SignatureException e) {
            throw new CatalogFailure(CatalogFailure.Reason.SIGNATURE, "공식 목록의 서명을 확인하지 못함", e);
        }
        Matcher m = COMMENT.matcher(comment);
        if (!m.matches()) throw new CatalogFailure(CatalogFailure.Reason.SIGNATURE, "이 목록의 서명이 아님: " + comment);
        return new Signed(ExtensionList.parse(index, true), Long.parseLong(m.group(1)));
    }
}
