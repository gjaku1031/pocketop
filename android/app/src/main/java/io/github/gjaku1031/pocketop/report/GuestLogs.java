package io.github.gjaku1031.pocketop.report;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import io.github.gjaku1031.pocketop.log.LogPick;

/** 보고에 담을 로그 파일의 끝. 뒷 스레드에서 */
final class GuestLogs {
    private static final int TAIL_BYTES = 1 << 20;
    private static volatile List<File> ubuntu = List.of();

    private GuestLogs() { }

    /** @param files 가상 머신의 기록 파일들, 오래된 것부터 */
    static void ubuntu(List<File> files) { ubuntu = List.copyOf(files); }

    /** 가상 머신의 기록에서 고른 줄: 앞 부팅과 이번 부팅 */
    static List<String> ubuntu() {
        List<String> out = new ArrayList<>();
        for (File f : ubuntu) out.addAll(tail(f, TAIL_BYTES, LogPick::ubuntu));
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
