package io.github.gjaku1031.pocketop.extension;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.regex.Pattern;

/** 깔린 확장의 이름을 엔진의 기록({@link Extensions#RECORDS})에서. 안드로이드 API 를 쓰지 않는다 (단위 시험) */
final class Installed {
    /** 스키마의 extensionId 보다 넓지만 다른 폴더를 가리킬 수는 없는 꼴 */
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9.-]{0,99}");
    /** 이름의 상한 (글자): 스키마의 text40 */
    static final int NAME = 40;

    private Installed() { }

    /** 환경에서 읽은 id 를 로그와 화면에 적을 꼴로: 환경에는 아무 글이나 넣을 수 있다. id 의 꼴이 아니면 "?" */
    static String word(String id) { return ID.matcher(id).matches() ? id : "?"; }

    /**
     * 기기 언어의 이름. 기록이 없으면 null. 설치 폴더의 manifest 는 깔린 뒤에 확장이 고칠 수 있다: 설치 때 거절했을 이름이면 id 를 준다. 깔거나 지우는 중이어도 이름을 준다: 그때 도는 스크립트도 사람이 허용한 것이다
     *
     * @param root 게스트의 최상단의 폰 쪽 자리
     */
    static String name(File root, File guestHome, String id, String language) {
        if (!ID.matcher(id).matches()) return null;
        JSONObject rec;
        try {
            rec = read(new File(guestHome, Extensions.RECORDS + "/" + id + ".json"));
            if (!id.equals(rec.optString("id"))) return null;
        } catch (IOException | JSONException e) {
            return null;
        }
        try {
            JSONObject name = read(new File(root, rec.getString("dir") + "/extension.json")).getJSONObject("name");
            Object given = name.has(language) ? name.get(language) : name.get("en");
            return given instanceof String s && s.codePointCount(0, s.length()) <= NAME && s.chars().noneMatch(c -> c < ' ') ? s : id;
        } catch (IOException | JSONException e) {
            return id;   // 설치 폴더를 아직 만들지 않았거나 이미 지웠다
        }
    }

    private static JSONObject read(File f) throws IOException, JSONException {
        return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }
}
