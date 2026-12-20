package io.github.gjaku1031.pocketop.screen.settings;

import android.content.res.AssetManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 앱에 담은 라이선스와 고지 (#15). 빌드가 저장소의 파일을 {@code assets/legal/<저장소 경로>} 로 넣는다 (app/build.gradle 의 legalAssets).
 * 경로를 그대로 두는 까닭: NOTICE 가 그 경로로 가리킨다.
 */
final class Legal {
    static final String INDEX = "legal.index";

    /** @param name 목록에 보일 이름, path 저장소 경로 */
    record Doc(String name, String path) { }

    private Legal() { }

    static List<Doc> list(AssetManager assets) throws IOException { return parse(read(assets, INDEX)); }

    static String text(AssetManager assets, Doc d) throws IOException { return read(assets, "legal/" + d.path); }

    /** 목록 글(줄마다 경로) → 우리 라이선스와 고지를 맨 앞에, 나머지는 이름 차례로 */
    static List<Doc> parse(String index) {
        List<Doc> out = new ArrayList<>();
        for (String p : index.split("\n")) if (!p.isEmpty()) out.add(new Doc(name(p), p));
        out.sort(java.util.Comparator.comparing((Doc d) -> d.path.contains("/")).thenComparing(Doc::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /** 파일 이름이 어디나 같은 것(LICENSE, COPYING)은 폴더 이름으로 */
    private static String name(String path) {
        String[] p = path.split("/");
        String file = p[p.length - 1].replaceFirst("\\.txt$", "");
        return p.length > 1 && file.matches("LICENSE|COPYING|THIRD_PARTY_NOTICES") ? p[p.length - 2] : file;
    }

    private static String read(AssetManager assets, String path) throws IOException {
        try (InputStream in = assets.open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
