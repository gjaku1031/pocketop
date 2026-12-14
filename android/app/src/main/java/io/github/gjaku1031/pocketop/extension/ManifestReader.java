package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * manifest 를 두 번에 나눠 읽는다 (규격 7장): 먼저 판을 가르는 다섯 항목만({@link #head}), 판이 맞을 때만 전체를({@link #full}).
 * 그래야 새 앱을 위한 manifest 가 옛 앱에서 "오류" 가 아니라 "업데이트가 필요해요" 로 보인다.
 */
@NotShown("틀린 곳: 로그와 만든 확장을 고치는 Claude 가 읽는다 (ADR-0064)")
final class ManifestReader {
    /** 이 앱이 아는 규격의 판 (지금은 하나뿐이라 가장 낮은 판도 같다) */
    static final int API = 1;
    /** 앞으로의 판에서도 꼴과 뜻이 바뀌지 않는 항목 (apiVersion 은 값이 달라지므로 따로 본다) */
    private static final List<String> STABLE = List.of("id", "name", "version", "minAppVersion");

    /** 판을 가르는 다섯 항목 */
    record Head(BigInteger apiVersion, String id, Map<String, Object> name, String version, String minAppVersion) { }

    private final ManifestSchema schema;

    /** @param schema 스키마 파일의 내용 (APK 의 assets) */
    ManifestReader(byte[] schema) throws BadManifestException { this.schema = new ManifestSchema(StrictJson.parse(schema)); }

    /** @param json {@link StrictJson} 으로 읽은 값 */
    Head head(Object json) throws BadManifestException {
        if (!(json instanceof Map<?, ?>)) throw new BadManifestException("schema", "object 이어야 함");
        Map<String, Object> m = Manifest.map(json);
        List<Problem> problems = new ArrayList<>();
        Object api = m.get("apiVersion");
        if (!(api instanceof Long) && !(api instanceof BigInteger)) problems.add(new Problem("/apiVersion", "schema", "정수여야 함"));
        for (String k : STABLE) problems.addAll(schema.checkField(k, m.get(k)));
        if (!problems.isEmpty()) throw new BadManifestException(problems);
        return new Head(new BigInteger(api.toString()), (String) m.get("id"), Manifest.map(m.get("name")), (String) m.get("version"), (String) m.get("minAppVersion"));
    }

    Manifest full(Object json) throws BadManifestException {
        List<Problem> problems = schema.check(json);
        if (problems.isEmpty()) problems = ManifestRules.check(new Manifest(Manifest.map(json)));
        if (!problems.isEmpty()) throw new BadManifestException(problems);
        return new Manifest(Manifest.map(json));
    }
}
