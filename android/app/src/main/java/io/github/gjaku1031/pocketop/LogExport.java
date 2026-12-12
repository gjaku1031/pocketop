package io.github.gjaku1031.pocketop;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 진단용 로그 내보내기 (#231): adb 가 없는 사용자도 문제를 알릴 수 있게, 앱 로그를 다운로드/Deck 에 글 파일 하나로.
 * 담는 것: Deck 판·기기, 이 앱(모든 프로세스, logcat 은 자기 uid 것만 보인다)의 logcat, files/gui 의 데스크탑 로그 끝부분.
 * 남에게 보낼 파일이라 줄마다 {@link #redact} 로 토큰·주소의 비밀 값을 가린다 (토큰은 원래 로그에 쓰지 않는다: CODING_STANDARDS).
 */
public final class LogExport {
    @NotShown("로그의 비밀 값 자리")
    static final String HIDDEN = "<가림>";
    /** GitHub 토큰 (fine-grained, classic·OAuth 등) */
    private static final Pattern TOKEN = Pattern.compile("github_pat_[A-Za-z0-9_]{20,}|\\bgh[pousr]_[A-Za-z0-9]{20,}");
    /** 주소 query 의 비밀 값 (로그에 찍힌 주소 등) */
    private static final Pattern SECRET_PARAM = Pattern.compile("([?&](?:token|access_token|key|password|secret)=)[^&\\s#]+", Pattern.CASE_INSENSITIVE);
    /** 데스크탑 로그마다 끝에서 이만큼만 */
    private static final int GUI_LOG_TAIL = 256 << 10;

    private LogExport() { }

    static String redact(String line) {
        String s = TOKEN.matcher(line).replaceAll(HIDDEN);
        return SECRET_PARAM.matcher(s).replaceAll("$1" + HIDDEN);
    }

    /** 다운로드/Deck/deck-log-날짜.txt 로. 돌려주는 값: 저장한 이름 (뒷 스레드에서) */
    @NotShown("로그 파일의 글")
    public static String export(Context c) throws IOException {
        String name = "deck-log-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.KOREA).format(new Date()) + ".txt";
        ContentResolver cr = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Pocketop");
        Uri u = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (u == null) throw new ShownFailure(Texts.get(R.string.export_no_file));
        boolean ok = false;
        try (OutputStream raw = cr.openOutputStream(u)) {
            if (raw == null) throw new ShownFailure(Texts.get(R.string.export_no_open));
            Writer w = new OutputStreamWriter(raw, StandardCharsets.UTF_8);
            w.write("Pocketop " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ", " + BuildConfig.BUILD_TYPE + ")\n");
            w.write("기기 " + Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) w.write("SoC " + Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL + "\n");
            w.write("\n== logcat ==\n");
            Process p = new ProcessBuilder("logcat", "-d", "-v", "threadtime").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) w.write(redact(line) + "\n");
            }
            File[] logs = new File(c.getFilesDir(), "gui").listFiles((d, n) -> n.endsWith(".log"));
            if (logs != null) {
                Arrays.sort(logs);
                for (File f : logs) {
                    w.write("\n== files/gui/" + f.getName() + " (끝 " + GUI_LOG_TAIL / 1024 + "KB) ==\n");
                    for (String line : tail(f).split("\n", -1)) w.write(redact(line) + "\n");
                }
            }
            w.flush();
            ok = true;
        } finally {
            if (!ok) cr.delete(u, null, null);
        }
        return Texts.get(R.string.export_where, name);
    }

    /** 터미널 로그·데스크탑 로그의 태그 (예전 폰 덱 로그 페이지의 거르기, #303 에서 MCP 로 옮김) */
    public static final String TERMINAL_TAGS = "Deck(Herdr|Remote|Keys|Ghostty)", DESKTOP_TAGS = "DeckGui|DeckAudio";

    /**
     * 이 프로세스의 최근 logcat (최근 것이 위, 최대 maxLines 줄, 줄은 260자로 자름, 비밀 값은 가림). 뒷 스레드에서.
     * 폰 덱의 로그 페이지(앱 로그·터미널 로그·데스크탑 로그)가 하던 읽기다: 화면은 없어졌고 MCP 로그 도구가 쓴다 (#302·#303).
     * @param tagRegex 태그 거르기 ({@link #TERMINAL_TAGS} 등), null 이면 전부 (입력 잡음 ViewPostIme 는 뺌)
     */
    @NotShown("로그 파일의 글")
    public static String recent(String tagRegex, int maxLines) throws IOException {
        Process p = new ProcessBuilder("logcat", "-d", "-v", "time", "-t", "800", "--pid=" + android.os.Process.myPid())
                .redirectErrorStream(true).start();
        Pattern pat = tagRegex == null ? null : Pattern.compile("[VDIWEF]/" + tagRegex + "\\b");
        java.util.List<String> lines = new java.util.ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (pat != null && !pat.matcher(line).find()) continue;
                if (pat == null && line.contains("ViewPostIme")) continue;
                lines.add(redact(line.length() > 260 ? line.substring(0, 260) + "…" : line));
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = lines.size() - 1; i >= 0 && i >= lines.size() - maxLines; i--) sb.append(lines.get(i)).append('\n');
        return sb.length() == 0 ? "기록이 없어요" : sb.toString();
    }

    private static String tail(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long start = Math.max(0, r.length() - GUI_LOG_TAIL);
            byte[] b = new byte[(int) (r.length() - start)];
            r.seek(start);
            r.readFully(b);
            return new String(b, StandardCharsets.UTF_8);
        }
    }
}
