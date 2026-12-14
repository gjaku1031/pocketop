package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 받을 수 있는 묶음 하나: 어디서 받고, 받은 것이 무엇이어야 하나.
 * 출처는 여기서 꺼낼 수 없다. {@link #receive} 가 받은 것의 묶음 해시를 목록과 (깔 때 남겨 둔 것은 {@link #kept} 가 장부와) 견준 뒤에 {@link Received} 에 담아 준다: 확인창의 "공식" 도, 묻지 않는 업데이트도,
 * 엔진의 기록도 그 출처에서 나오므로 해시가 다른 것은 어디에서도 공식이 되지 못한다 (ADR-0041 결정 5).
 */
final class Offer {
    /** 묶음이 든 tar.gz. 연 쪽이 닫는다 */
    interface Archive { InputStream open() throws IOException; }

    /**
     * 받아서 푼 묶음. 이 뒤에 바뀐 파일은 엔진이 digest 와 견주어 알아챈다.
     *
     * @param digest 푼 것의 묶음 해시. 목록의 것이면 목록의 해시와 같다
     */
    record Received(Bundle bundle, String digest, Origin origin) { }

    private final Archive archive;
    /** 목록의 항목. 목록의 것이 아니면 null */
    private final ExtensionEntry listed;
    /** 깔 때 폰에 남긴 것이면 그 장부의 줄. 아니면 null */
    private final PhoneRecords.Entry kept;
    private final File folder;
    /** 공식 목록이 내렸으면 그 까닭, 아니면 null 을 준다 */
    private final Supplier<String> withdrawn;
    /** 목록의 것도 남긴 것도 아닐 때의 출처 */
    private final Origin unlisted;

    private Offer(Archive archive, ExtensionEntry listed, PhoneRecords.Entry kept, File folder, Supplier<String> withdrawn) { this(archive, listed, kept, folder, withdrawn, Origin.FILE); }

    private Offer(Archive archive, ExtensionEntry listed, PhoneRecords.Entry kept, File folder, Supplier<String> withdrawn, Origin unlisted) {
        this.unlisted = unlisted;
        this.archive = archive;
        this.listed = listed;
        this.kept = kept;
        this.folder = folder;
        this.withdrawn = withdrawn;
    }

    /** @param archive 그 항목의 저장소를 고정한 커밋에서 통째로 묶은 것 */
    static Offer listed(ExtensionEntry e, Archive archive) { return new Offer(archive, e, null, null, () -> null); }

    /** 사람이 고르거나 디버그 명령으로 넣은 파일: 견줄 것이 없어 늘 확인 안 된 것이다 */
    static Offer file(Archive archive) { return new Offer(archive, null, null, null, () -> null); }

    /** 우분투의 Claude 가 만든 것 (ADR-0064) @param archive 앱 폴더에 떠 둔 사본 ({@link Extensions#installMade}) */
    static Offer made(Archive archive) { return new Offer(archive, null, null, null, () -> null, Origin.MADE); }

    /**
     * 깔 때 폰에 남긴 묶음. 받을 것이 없다. 파일로 넣어 목록에 없는 확장도 이것으로 다시 깐다 (#167)
     *
     * @param withdrawn 부르는 때의 공식 목록이 그것을 내렸으면 그 까닭, 아니면 null
     */
    static Offer kept(File folder, PhoneRecords.Entry e, Supplier<String> withdrawn) { return new Offer(null, null, e, folder, withdrawn); }

    /** 공식 목록이 내린 것이면 까닭을 말하며 던진다. 목록에서 받는 것은 고를 때 이미 목록에서 찾았다 */
    void mustStand() throws ShownFailure {
        String why = withdrawn.get();
        if (why != null) throw new ShownFailure(Texts.get(R.string.market_gone, why));
    }

    /**
     * 받아서 풀고, 목록이 말한 그 묶음인지 본다. 아니면 던진다.
     *
     * @param into    비어 있는 앱 폴더. 묶음 폴더가 된다
     * @param stopped 사람이 그만뒀나. 받는 동안 묻는다 ({@link BundleArchive.Stopped})
     */
    Received receive(File into, BooleanSupplier stopped) throws IOException {
        if (kept != null) {
            mustStand();
            if (!folder.isDirectory()) throw new ShownFailure(Texts.get(R.string.ext_back_no_bundle));
            return kept(Bundle.kept(folder), kept);
        }
        Bundle bundle;
        try (InputStream in = archive.open()) { bundle = BundleArchive.unpack(in, listed == null ? "" : listed.path, into, stopped); }
        String digest = bundle.digest();
        if (listed == null) return new Received(bundle, digest, unlisted);
        listed.confirmDigest(digest);
        return new Received(bundle, digest, Origin.of(listed));
    }

    /** 태그 없는 저장소의 끝 커밋이라, 판 번호가 같아도 깔린 것과 내용이 다를 수 있다 ({@link ExtensionEntry#untagged}) */
    boolean untagged() { return listed != null && listed.untagged(); }

    /**
     * 깔 때 남겨 둔 묶음 (규격 5.4). 장부의 해시와 같을 때만 장부에 적힌 출처를 얻는다: 깔 때 {@link #receive} 가 준 그 출처다. 아니면 던진다.
     */
    static Received kept(Bundle bundle, PhoneRecords.Entry e) throws IOException {
        String digest = bundle.digest();
        Origin from = digest.equals(e.digest()) ? Origin.recorded(e.origin()) : null;
        if (from == null) throw new ShownFailure(Texts.get(R.string.ext_back_no_bundle));
        return new Received(bundle, digest, from);
    }

    /** 해시는 맞아도 목록이 말한 것과 다른 확장이거나 다른 판이면 던진다: 사람은 목록의 이름과 판을 보고 골랐다 */
    void confirm(ManifestReader.Head head) throws IOException {
        if (unlisted == Origin.MADE && !Repository.made(head.id())) throw new ShownFailure(Texts.get(R.string.ext_made_id, head.id()));
        if (listed != null) listed.confirmManifest(head.id(), head.version());
        if (kept != null && (!head.id().equals(kept.id()) || !head.version().equals(kept.version()))) throw new ShownFailure(Texts.get(R.string.ext_back_no_bundle));
    }
}
