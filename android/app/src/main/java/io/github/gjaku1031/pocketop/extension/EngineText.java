package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.UntrustedText.word;

import android.util.Log;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 엔진의 답에 든 이름(code)을 사람에게 보일 글로 (규격 5장). 엔진의 이름이 늘었는데 여기 없으면 EngineTextTest 가 알린다.
 * 경로와 패키지 이름은 확장이 고른 것이라 {@link UntrustedText} 를 거친다.
 */
final class EngineText {
    /** 이름을 늘어놓는 줄의 상한. 나머지는 수로 */
    private static final int NAMES = 5;

    private EngineText() { }

    /** 거절과 실패의 까닭. 모르는 이름이면 "알 수 없는 문제" */
    static String reason(JSONObject error) {
        String path = word(error.optString("path"));
        return switch (error.optString("code")) {
            case "already-installed" -> Texts.get(R.string.ext_why_installed, error.optString("version"));
            case "older-version" -> Texts.get(R.string.ext_why_older, error.optString("version"));
            case "needed-by" -> Texts.get(R.string.ext_why_needed, names(error.optJSONArray("ids")));
            case "no-space" -> FailureText.Reason.SPACE.text();
            case "command-exists" -> Texts.get(R.string.ext_why_command, word(error.optString("name")));
            case "own-exists" -> Texts.get(R.string.ext_why_exists, path);
            case "path-forbidden" -> Texts.get(R.string.ext_why_forbidden, path);
            case "path-is-guest-file" -> Texts.get(R.string.ext_why_app_file, path);
            case "path-overlap" -> Texts.get(R.string.ext_why_overlap, path, error.optString("other"));
            case "mode-needs-file" -> Texts.get(R.string.ext_why_folder, path);
            case "bad-manifest", "command-missing", "script-missing" -> Fit.BROKEN.get();
            case "apt-failed" -> Texts.get(R.string.ext_why_apt, names(error.optJSONArray("packages")));
            case "package-query-failed" -> Texts.get(R.string.ext_why_query);
            case "package-removed", "package-downgraded", "protected-changed" -> Texts.get(R.string.ext_why_packages, names(error.optJSONArray("packages")));
            case "script-failed" -> Texts.get(R.string.ext_why_script, error.optString("exit"));
            case "script-timeout" -> Texts.get(R.string.ext_why_timeout);
            case "cancelled" -> Texts.get(R.string.ext_why_cancelled);
            case "bundle-changed", "asset-changed" -> Texts.get(R.string.ext_why_changed);
            case "unknown-state" -> Texts.get(R.string.ext_why_unknown_state);
            case "not-installed" -> Texts.get(R.string.ext_why_not_installed);
            default -> FailureText.Reason.OTHER.text();   // engine-error, usage, bad-name: 앱이나 엔진의 잘못이라 사람이 할 일이 없다
        };
    }

    /** 답 하나가 알릴 것 모두: 끊겼던 일, 선언 밖에 한 일, 남긴 것. 같은 줄은 한 번 */
    static List<String> lines(JSONObject answer) {
        Set<String> out = new LinkedHashSet<>();
        for (JSONObject r : objects(answer.optJSONArray("recovered"))) recovered(out, r);
        JSONObject result = answer.optJSONObject("result");
        if (result != null) result(out, result);
        notes(out, answer.optJSONArray("notes"));
        return new ArrayList<>(out);
    }

    /** 끊긴 일 하나를 되돌리거나 끝낸 것 (엔진의 recover) */
    private static void recovered(Set<String> out, JSONObject r) {
        int text = switch (r.optString("now")) {
            case "rolled-back" -> R.string.ext_recovered_install;
            case "kept" -> R.string.ext_recovered_update;
            case "installed" -> R.string.ext_recovered_installed;
            case "updated" -> R.string.ext_recovered_updated;
            case "removed" -> R.string.ext_recovered_removal;
            default -> R.string.ext_recovered_unknown;
        };
        out.add(Texts.get(text, r.optString("id"), r.optString("version")));
        result(out, r);
    }

    /** 설치나 제거의 결과. with 는 한 요청으로 함께 다룬 다른 확장들의 것이다 */
    private static void result(Set<String> out, JSONObject r) {
        for (JSONObject one : objects(r.optJSONArray("recovered"))) recovered(out, one);
        for (JSONObject one : objects(r.optJSONArray("with"))) result(out, one);
        for (JSONObject one : objects(r.optJSONArray("adopted"))) result(out, one);   // 이어받아 지운 옛 확장의 남긴 파일과 알림 (#216)
        group(out, R.string.ext_note_undeclared_package, r.optJSONArray("undeclaredPackages"));
        group(out, R.string.ext_note_undeclared_file, r.optJSONArray("undeclaredFiles"));
        group(out, R.string.ext_note_touched, r.optJSONArray("touched"));
        for (JSONObject k : objects(r.optJSONArray("kept"))) kept(out, k, R.string.ext_note_file_left);
        for (JSONObject b : objects(r.optJSONArray("restored")))
            if (b.has("replaced")) out.add(Texts.get(R.string.ext_note_aside, word(b.optString("path")), word(b.optString("replaced"))));
        notes(out, r.optJSONArray("notes"));
        boolean moved = any(r, "kept", "original") || any(r, "restored", "replaced") || any(r, "notes", "replaced");
        if (moved && r.has("replacedDays")) out.add(Texts.get(R.string.ext_note_aside_days, r.optInt("replacedDays")));
    }

    private static boolean any(JSONObject r, String list, String key) { return objects(r.optJSONArray(list)).stream().anyMatch(o -> o.has(key)); }

    /** 함께 다룬 다른 확장의 id 들 (엔진의 with) */
    static String with(JSONObject result) {
        List<String> ids = new ArrayList<>();
        for (JSONObject one : objects(result.optJSONArray("with"))) ids.add(one.optString("id"));
        return String.join(", ", ids);
    }

    private static void notes(Set<String> out, JSONArray notes) {
        for (JSONObject n : objects(notes)) note(out, n);
    }

    private static void note(Set<String> out, JSONObject n) {
        String path = word(n.optString("path")), code = n.optString("code");
        switch (code) {
            case "undeclared-package" -> out.add(Texts.get(R.string.ext_note_undeclared_package, word(n.optString("name"))));
            case "undeclared-touched" -> out.add(Texts.get(R.string.ext_note_touched, path));
            case "undeclared-unknown" -> out.add(Texts.get(R.string.ext_note_unknown));
            case "undeclared-left", "file-left", "data-left" -> out.add(Texts.get(R.string.ext_note_file_left, path));
            case "file-failed" -> kept(out, n, R.string.ext_note_file_failed);
            case "leftover-replaced", "edited-copy-aside" -> out.add(Texts.get(R.string.ext_note_aside, path, word(n.optString("replaced"))));
            case "backup-kept" -> out.add(Texts.get(R.string.ext_note_backup, path));
            case "package-left" -> out.add(Texts.get(R.string.ext_note_package_left, word(n.optString("name"))));
            case "package-remove-failed" -> group(out, R.string.ext_note_package_left, n.optJSONArray("packages"));
            case "package-restored" -> group(out, R.string.ext_note_package_back, n.optJSONArray("packages"));
            case "package-restore-failed" -> group(out, R.string.ext_note_package_lost, n.optJSONArray("packages"));
            case "packages-unknown" -> out.add(Texts.get(R.string.ext_note_packages_unknown));
            case "reload-failed" -> out.add(Texts.get(R.string.ext_note_reload, n.optString("exit")));
            case "theme-wallpaper-later" -> out.add(Texts.get(R.string.theme_note_wallpaper));
            case "theme-revert-failed" -> out.add(Texts.get(R.string.theme_note_revert, n.optString("exit")));
            case "uninstall-script-failed" -> out.add(Texts.get(R.string.ext_note_uninstall, n.optString("exit")));
            case "step-failed" -> out.add(Texts.get(R.string.ext_note_step));
            default -> Log.w(Extensions.TAG, "보이지 않는 알림: " + n);   // cleanup-failed: 깔린 것에는 영향이 없다
        }
    }

    /** 남긴 파일 하나. 설치 전 사본을 따로 두었으면 그 자리도 */
    private static void kept(Set<String> out, JSONObject k, @StringRes int text) {
        String line = Texts.get(text, word(k.optString("path")));
        out.add(k.has("original") ? line + " " + Texts.get(R.string.ext_note_original, word(k.optString("original"))) : line);
    }

    private static void group(Set<String> out, @StringRes int text, JSONArray names) {
        if (names != null && names.length() > 0) out.add(Texts.get(text, names(names)));
    }

    /** 답 안의 이름 목록 그대로 */
    static List<String> strings(JSONObject r, String key) {
        List<String> out = new ArrayList<>();
        JSONArray a = r.optJSONArray(key);
        for (int i = 0; a != null && i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    private static String names(JSONArray a) {
        if (a == null) return "";
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < a.length() && i < NAMES; i++) shown.add(word(a.optString(i)));
        String list = String.join(", ", shown);
        return a.length() <= NAMES ? list : Texts.get(R.string.ext_and_more, list, a.length() - NAMES);
    }

    private static List<JSONObject> objects(JSONArray a) {
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
        return out;
    }
}
