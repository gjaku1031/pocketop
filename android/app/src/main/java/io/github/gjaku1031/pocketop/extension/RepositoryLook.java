package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.Trees;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * 개발자 옵션에서 넣은 주소의 저장소를 받아, 든 확장을 커뮤니티 목록의 항목과 같은 꼴로 만든다 (결정 92, 규격 2장). 색인(tools/ci/ext-index.py)이 할 일을 폰에서 한 저장소에만 한다.
 * 여기서 낸 해시는 그 뒤에 바뀐 것을 알아채게 할 뿐이다: 사람이 깔기로 하면 다시 받아 그 해시와 견주고, "확인 안 됨" 으로 묻는다.
 *
 * @param entries 찾은 확장
 * @param notes   빼놓은 묶음과 그 까닭
 */
record RepositoryLook(List<ExtensionEntry> entries, List<String> notes) {
    /** 저장소 하나에서 보는 묶음의 수 (색인과 같다) */
    private static final int MAX_BUNDLES = 20;
    /** 받는 압축 파일의 상한. 다 받은 뒤에 풀어 보므로 폰의 자리를 먼저 지킨다 */
    private static final long MAX_DOWNLOAD = 256L << 20;

    /**
     * @param work    이 일만 쓰는 앱의 폴더. 비우고 시작해 지우고 끝난다
     * @param stopped 참이면 {@link BundleArchive.Stopped}
     */
    static RepositoryLook at(Catalog catalog, Repository from, File work, BooleanSupplier stopped) throws IOException {
        Catalog.Pin pin = catalog.pin(from);
        Trees.removeTree(work);
        Files.createDirectories(work.toPath());
        try {
            File gz = new File(work, "repository.tar.gz");
            try (InputStream in = catalog.archive(from, pin)) { save(in, gz, stopped); }
            List<String> folders;
            try (InputStream in = Files.newInputStream(gz.toPath())) { folders = BundleArchive.folders(in, stopped); }
            if (folders.isEmpty()) throw new ShownFailure(Texts.get(R.string.market_add_none));
            List<ExtensionEntry> entries = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            for (String path : folders.subList(0, Math.min(MAX_BUNDLES, folders.size()))) {
                File into = new File(work, "bundle-" + (entries.size() + notes.size()));
                Files.createDirectories(into.toPath());
                String shown = path.isEmpty() ? "/" : UntrustedText.word(path);
                try (InputStream in = Files.newInputStream(gz.toPath())) {
                    Bundle b = BundleArchive.unpack(in, path, into, stopped);
                    if (!(StrictJson.parse(b.manifest()) instanceof Map<?, ?> json) || !(json.get("id") instanceof String id)) throw new BadManifestException("file", "객체가 아니거나 id 가 없음");
                    if (!from.mayOwn(id)) {
                        notes.add(Texts.get(R.string.market_add_owner, shown, from.owner.toLowerCase(java.util.Locale.ROOT)));
                        continue;
                    }
                    ExtensionEntry e = ExtensionEntry.added(from, path, pin, b.digest(), new JSONObject(new String(b.manifest(), StandardCharsets.UTF_8)));
                    if (entries.stream().anyMatch(o -> o.id.equals(e.id))) throw new BadManifestException("bundle", "같은 id 의 묶음이 또 있음: " + id);
                    entries.add(e);
                } catch (BadManifestException | JSONException e) {
                    Log.w(Extensions.TAG, from + " 의 묶음을 뺌: " + path, e);
                    notes.add(Texts.get(R.string.market_add_bad, shown));
                }
            }
            if (folders.size() > MAX_BUNDLES) {
                Log.w(Extensions.TAG, from + " 의 묶음 " + folders.size() + "개 가운데 " + MAX_BUNDLES + "개만 봄");
                notes.add(Texts.get(R.string.market_add_many, MAX_BUNDLES, folders.size() - MAX_BUNDLES));
            }
            return new RepositoryLook(List.copyOf(entries), List.copyOf(notes));
        } finally {
            Trees.removeTree(work);
        }
    }

    private static void save(InputStream in, File to, BooleanSupplier stopped) throws IOException {
        try (OutputStream out = Files.newOutputStream(to.toPath())) {
            byte[] buf = new byte[1 << 16];
            long left = MAX_DOWNLOAD;
            for (int n; (n = in.read(buf)) >= 0; ) {
                if (stopped.getAsBoolean()) throw new BundleArchive.Stopped();
                if ((left -= n) < 0) throw new ShownFailure(Texts.get(R.string.market_add_big, MAX_DOWNLOAD >> 20));
                out.write(buf, 0, n);
            }
        }
    }
}
