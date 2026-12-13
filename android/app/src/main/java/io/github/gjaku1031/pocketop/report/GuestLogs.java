package io.github.gjaku1031.pocketop.report;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** 보고에 담을 우분투 쪽의 글: 로그 파일의 끝과 확장의 기록. 뒷 스레드에서 */
final class GuestLogs {
    private static final int TAIL_BYTES = 192 << 10, SCRIPT_TAIL_BYTES = 16 << 10;

    /** 확장 하나 (규격 5장의 기록에서) */
    record Extension(String id, String version, String state) { }

    private GuestLogs() { }

    static List<String> install(File files) { return tail(new File(files, "guest-install.log"), TAIL_BYTES, l -> true); }
    static List<String> desktop(File files) { return tail(new File(files, "gui/app.log"), TAIL_BYTES, LogPick::desktop); }
    static List<String> compositor(File files) { return tail(new File(files, "gui/wayland.log"), TAIL_BYTES, LogPick::compositor); }

    /** 확장 스크립트의 로그. 이름은 엔진이 정한 셋이다. 확장이 띄운 프로그램의 로그에는 무엇이든 들 수 있어 터미널이 죽은 자리만 고른다 */
    static List<String> scripts(File home, List<Extension> extensions) {
        List<String> out = new ArrayList<>();
        for (Extension e : extensions) for (String which : new String[]{"install", "uninstall", "reload"}) {
            add(out, e, which, tail(log(home, e, which), SCRIPT_TAIL_BYTES, l -> true));
        }
        for (Extension e : extensions) {
            File dir = log(home, e, "install").getParentFile();
            if (dir != null && dir.isDirectory()) for (String name : names(dir)) {
                if (name.matches("(?:service|startup|tile|widget|setting)-[a-z0-9-]{1,99}\\.log")) add(out, e, name.substring(0, name.length() - 4), tail(new File(dir, name), TAIL_BYTES, LogPick::guestCrash));
            }
        }
        return out;
    }

    private static File log(File home, Extension e, String which) { return new File(home, ".local/state/pocketop/ext/" + e.id + "/log/" + which + ".log"); }

    private static void add(List<String> out, Extension e, String which, List<String> lines) {
        if (lines.isEmpty()) return;
        out.add("-- " + e.id + " " + which);
        out.addAll(lines);
    }

    /** 깔린 확장. 우분투의 폴더는 셸로 나열한다 (F-30) */
    static List<Extension> extensions(File home) {
        List<Extension> out = new ArrayList<>();
        File records = new File(home, ".local/state/pocketop/engine/records");
        if (!records.isDirectory()) return out;
        for (String name : names(records)) {
            if (!name.matches("[a-z0-9][a-z0-9._-]{0,99}\\.json")) continue;
            try {
                JSONObject o = new JSONObject(String.join("\n", tail(new File(records, name), 4 << 20, l -> true)));
                out.add(new Extension(name.substring(0, name.length() - 5), word(o, "version"), word(o, "state")));
            } catch (JSONException e) {
                out.add(new Extension(name.substring(0, name.length() - 5), "?", "?"));
            }
        }
        return out;
    }

    /** 기록은 우분투의 파일이라 아무 글이나 들 수 있다: 판과 상태의 꼴인 것만 */
    private static String word(JSONObject o, String key) {
        String v = o.optString(key);
        return v.matches("[A-Za-z0-9.+-]{1,32}") ? v : "?";
    }

    private static List<String> names(File dir) {
        List<String> out = new ArrayList<>();
        try {
            Process p = new ProcessBuilder("/system/bin/ls", "-1", dir.getPath()).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) out.add(l);
            }
        } catch (IOException e) {
            Log.w(AndroidReport.TAG, "확장의 기록을 나열하지 못함", e);
        }
        return out;
    }

    /**
     * 파일의 끝. 없으면 빈 목록. 링크를 거치는 파일은 읽지 않는다: 우분투의 프로그램이 로그 자리에 다른 파일을 가리키는 링크를 두면
     * 그 파일이 보고에 실린다
     */
    static List<String> tail(File f, int bytes, Predicate<String> pick) {
        List<String> out = new ArrayList<>();
        try {
            if (!f.isFile() || !direct(f)) return out;
            byte[] b;
            boolean cut;
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                long start = Math.max(0, r.length() - bytes);
                cut = start > 0;
                b = new byte[(int) (r.length() - start)];
                r.seek(start);
                r.readFully(b);
            }
            String[] lines = new String(b, StandardCharsets.UTF_8).split("[\r\n]+");
            // 잘린 첫 줄은 버린다: 이름 없이 값만 남은 줄은 가리지 못한다
            for (int n = cut ? 1 : 0; n < lines.length; n++) if (pick.test(lines[n])) out.add(lines[n]);
        } catch (IOException e) {
            Log.w(AndroidReport.TAG, "로그 파일을 읽지 못함: " + f.getName(), e);
        }
        return out;
    }

    /** 파일부터 앱의 files 폴더까지 링크가 없다. files 의 위는 안드로이드가 링크로 이어 두기도 해서 끝까지 보지 않는다 */
    private static boolean direct(File f) {
        File at = f;
        for (int n = 0; n < 16 && at != null && !at.getName().equals("files"); n++, at = at.getParentFile())
            if (java.nio.file.Files.isSymbolicLink(at.toPath())) return false;
        return true;
    }
}
