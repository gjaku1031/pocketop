package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.map;
import static io.github.gjaku1031.pocketop.extension.Manifest.strings;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 이 폰의 Pocketop 에 깔 수 있는가 (규격 3.2 의 표). 표의 차례로 처음 걸린 까닭 하나를 답하고, 맞으면 null 이다.
 * manifest 를 두 번에 나눠 읽으므로 ({@link ManifestReader}) 여기도 둘로 나뉜다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class Fit {
    /** 우분투가 어디까지 깔렸나 */
    enum Ubuntu { NONE, BASE, DESKTOP }

    /** 기기와 앱의 지금 */
    interface Device {
        /** 앱의 판. 꼬리가 붙을 수 있다 ("0.2.0-dev.5") */
        String appVersion();
        /** 이 기기가 도는 ABI */
        List<String> abis();
        Ubuntu ubuntu();
        /** 규격의 능력 이름. 모르는 이름은 없는 것이다 */
        boolean has(String capability);
        /** 앱에 든 기능 가운데 확장으로 켤 수 있는 것의 이름 */
        Set<String> builtins();
        /** debug 종류의 앱이다 ({@link AppFeatures#opens}) */
        boolean debug();
    }

    private static final Pattern APP_VERSION = Pattern.compile("([0-9]+\\.[0-9]+\\.[0-9]+)(-.*)?");

    private Fit() { }

    /** 앱의 판이 견줄 수 있는 꼴인가. 아니면 {@link #head} 가 minAppVersion 을 보지 않는다: 부르는 쪽이 로그에 남긴다 */
    static boolean readable(String appVersion) { return APP_VERSION.matcher(appVersion).matches(); }

    /** 표의 1·2: 판 */
    static ShownText head(ManifestReader.Head h, Device d) {
        // TODO(#28): 판 번호가 X.Y.Z 가 되면 읽을 수 없는 판을 지나가게 하는 이 길을 없앤다. 지금 개발 빌드의 판은 커밋 해시다
        Matcher app = APP_VERSION.matcher(d.appVersion());
        if (app.matches() && Versions.compare(h.minAppVersion(), app.group(1)) > 0) return ShownText.of(R.string.ext_fit_update_to, h.minAppVersion());
        if (h.apiVersion().compareTo(BigInteger.valueOf(ManifestReader.API)) > 0) return ShownText.of(R.string.ext_fit_update);
        return h.apiVersion().compareTo(BigInteger.valueOf(ManifestReader.API)) < 0 ? ShownText.of(R.string.ext_fit_old) : null;
    }

    /** 표의 3~6. 3 의 "규격에 맞지 않음" 은 읽는 쪽이 {@link #BROKEN} 으로 답하고, 7(의존과 출처)은 {@link Dependencies} 가 본다 */
    static ShownText rest(Manifest m, Origin from, Device d) {
        if (!owned(m.id(), from)) return BROKEN;
        ShownText untrusted = trusted(m, from.outside());
        return untrusted != null ? untrusted : phone(m, d);
    }

    /**
     * 목록 밖의 확장이 공식 확장만 청할 수 있는 권한이나 앱 기능을 청하나. 파일에서 깐 것은 받는다: 목록에 올리기 전에 폰에서 써 볼 수 있게.
     * MCP 는 개발자 옵션이 켜져 있는 동안 쓰고 ({@link Extensions#mayUseMcp}, #216), 검색창은 debug 종류의 앱에서만 켜진다 ({@link AppFeatures#opens})
     */
    static ShownText trusted(Manifest m, boolean outside) {
        boolean asks = m.mcp() != null || !AppFeatures.official(m).isEmpty();
        return asks && outside ? ShownText.of(R.string.ext_fit_official) : null;
    }

    /** {@link #rest} 에서 출처를 뺀 것: 아직 받지 않은 목록의 항목이나 이미 깔린 것이 이 폰에 맞나 */
    static ShownText phone(Manifest m, Device d) {
        if (!d.builtins().containsAll(builtins(m))) return BROKEN;
        if (strings(m.json(), "platforms").stream().noneMatch(d.abis()::contains)) return ShownText.of(R.string.ext_fit_device);
        if (d.ubuntu() == Ubuntu.NONE && !m.ubuntu().equals("none")) return ShownText.of(R.string.ext_fit_ubuntu);
        if (m.ubuntu().equals("desktop") && d.ubuntu() != Ubuntu.DESKTOP) return ShownText.of(R.string.ext_fit_desktop);
        for (String c : strings(m.json(), "capabilities"))
            if (!d.has(c)) return c.equals("wireless-debugging") ? ShownText.of(R.string.ext_fit_wireless) : ShownText.of(R.string.ext_fit_capability, c);
        return null;
    }

    /** manifest 나 묶음이 틀렸다 */
    static final ShownText BROKEN = ShownText.of(R.string.ext_fit_broken);

    /** 목록 밖의 저장소는 {@code <소유자>.<이름>}, 폰에서 만든 것은 {@code my.<이름>} 만 쓴다 (규격 3.1): 남의 확장이나 공식 확장인 척하지 못하게 */
    private static boolean owned(String id, Origin from) {
        return switch (from.kind()) {
            case REPOSITORY -> from.repository().mayOwn(id);
            case MADE -> Repository.made(id);
            default -> true;
        };
    }

    /** 확장이 켜려는 앱 기능. 위젯의 원천은 아니다: 모르는 원천은 "—" 로 보일 뿐이다 (규격 3.6) */
    static List<String> builtins(Manifest m) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> t : m.items("tiles")) out.add((String) map(t.get("action")).get("builtin"));
        for (Map<String, Object> w : m.items("widgets")) out.add((String) map(w.get("tap")).get("builtin"));
        for (Map<String, Object> s : m.items("settings")) out.add((String) s.get("builtin"));
        out.removeIf(Objects::isNull);
        return out;
    }
}
