package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.extension.WornTheme;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/**
 * 다른 패키지의 앱이 만든 백업의 설정을 옮기는 표 (#103). 같은 앱의 백업은 모두 그대로 넣지만, 다른 앱의 값은 종류와 뜻이 다를 수 있고
 * (종류가 다른 값을 읽으면 앱이 죽는다) 그 앱에만 맞는 값도 있어, 아는 것만 옮기고 나머지는 이름을 알린다. 표는 ADR-0023 에 있다.
 */
final class ImportPrefs {
    /** 그 앱이 이 폰에서 얻은 것이라 옮길 수 없는 파일: 무선 디버깅 페어링, 물어본 권한, 종료 여부, 모니터 경주의 시험 값과 토큰, 기기 능력 */
    private static final Set<String> OWN = new HashSet<>(Arrays.asList("pocketop-pacesetter", "setup", "pocketop-off", "pocketop-connect-race", "pocketop-capability"));

    /** 옮길 값. 지금 앱의 설정에 얹는다 (여기 없는 키는 그대로 둔다) */
    final Map<String, Map<String, Object>> kept = new LinkedHashMap<>();
    /** 옮기지 못한 값의 이름 ("파일/키"). {@link #OWN} 과 없앤 설정은 세지 않는다 */
    final List<String> left = new ArrayList<>();

    ImportPrefs(Map<String, Map<String, Object>> from) {
        for (Map.Entry<String, Map<String, Object>> file : from.entrySet()) {
            String store = file.getKey();
            if (OWN.contains(store) || !BackupPrefs.included(store)) continue;
            for (Map.Entry<String, Object> e : (store.equals("pocketop") ? WornTheme.without(file.getValue()) : file.getValue()).entrySet()) {
                String key = e.getKey();
                if (PocketopSettings.IMPORT_RULE.retired(store, key)) continue;
                Object v = translate(store, key, e.getValue());
                if (fits(store, key, v)) kept.computeIfAbsent(store, s -> new LinkedHashMap<>()).put(key, v);
                else left.add(store + "/" + key);
            }
        }
    }

    /** 이름은 같고 값의 종류가 달라진 설정. 자동 시작은 참·거짓이었다가 선택 항목이 됐다 (#15) */
    private static Object translate(String store, String key, Object v) {
        return store.equals("pocketop") && key.equals(PocketopSettings.AUTO_START) && v instanceof Boolean ? ((Boolean) v ? "on" : "off") : v;
    }

    private static boolean fits(String store, String key, Object v) {
        // 문라이트 기기 번호는 페어링 키(files/moonlight/client.*)와 한 벌이고, gui-pace 는 화면 박자를 고른 값이다
        if (store.equals("moonlight") && key.equals("uniqueId") || store.equals("gui-pace") && key.equals("pace")) return v instanceof String;
        if (!store.equals("pocketop") && !store.equals("moonlight")) return false;
        Class<?> type = PocketopSettings.IMPORT_RULE.type(store, key);
        return type != null && type.isInstance(v) && PocketopSettings.IMPORT_RULE.valid(store, key, v);
    }
}
