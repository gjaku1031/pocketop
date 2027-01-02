package io.github.gjaku1031.pocketop.gui;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import io.github.gjaku1031.pocketop.capability.VideoChip;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayException;
import io.github.gjaku1031.pocketop.relay.RelayProcess;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 데스크탑의 프로그램이 영상을 폰의 영상 칩으로 풀지(고르면 만들지도) 정하는 일 (ADR-0087). 데스크탑을 켜기 직전에 쓸 코덱을 우분투에 알리고({@code vm/session/video}),
 * 그 데스크탑이 쓰는 것을 답으로 받는다. 설정은 데스크탑을 새로 켤 때만 듣는다: 떠 있는 것은 뜰 때의 것을 그대로 쓴다
 */
final class GuestVideo {
    private static final String COMMAND = "/run/pocketop/bin/pocketop-video";
    /** 드라이버를 풀고 환경을 적는 데 두는 한도 (초) */
    private static final int SECONDS = 10;
    /** 코덱 뒤에 붙는 낱말: 만드는 것도 칩으로 ({@link PocketopSettings#VIDEO_ENCODE}) */
    static final String ENCODE = "encode";

    private final Relay relay;
    private final Supplier<List<String>> wanted;

    /**
     * @param dialer 게스트에 거는 길
     * @param wanted 켤 코덱 ({@link #wanted})
     */
    GuestVideo(RelayDialer dialer, Supplier<List<String>> wanted) {
        relay = new Relay(dialer);
        this.wanted = wanted;
    }

    /**
     * 설정이 켜져 있으면 칩이 푸는 코덱. 스위치는 메인 프로세스가 바꾸고 데스크탑은 {@code :gpu} 가 켜므로 파일이 바뀌었으면 다시 읽는다.
     *
     * @param c 아무 Context
     * @return 켤 코덱, 만드는 것도 켰으면 끝에 {@link #ENCODE}. 꺼져 있거나 칩이 없거나 이 APK 에 데몬이 들어 있지 않으면 빈 목록
     */
    @SuppressWarnings("deprecation")
    static List<String> wanted(Context c) {
        SharedPreferences p = c.getSharedPreferences("pocketop", Context.MODE_MULTI_PROCESS);
        boolean on = "on".equals(p.getString(PocketopSettings.VIDEO_DECODE, "off"));
        if (!on || !new File(c.getApplicationInfo().nativeLibraryDir, "libpocketopvideo.so").exists()) return List.of();
        return words(VideoChip.codecs(), "on".equals(p.getString(PocketopSettings.VIDEO_ENCODE, "off")) && VideoChip.encodes());
    }

    /** 칩이 푸는 것이 하나도 없으면 만드는 것만 켜지는 않는다: 드라이버가 통째로 빠진다 */
    static List<String> words(List<String> codecs, boolean encode) {
        if (codecs.isEmpty() || !encode) return codecs;
        List<String> all = new ArrayList<>(codecs);
        all.add(ENCODE);
        return all;
    }

    /**
     * 켜거나 끈다. 정하지 못해도 데스크탑은 뜬다: 영상만 우분투의 CPU 로 푼다.
     *
     * @return 이 데스크탑이 쓰는 코덱 (사이를 띄운 글). 쓰지 않으면 빈 글, 우분투의 프로그램이 답하지 못해 모르면 null
     * @throws IOException 우분투에 아직 붙지 못함. 세션을 켜는 쪽이 조금 뒤 다시 한다
     */
    String settle() throws IOException {
        List<String> argv = new ArrayList<>(List.of(COMMAND));
        argv.addAll(wanted.get());
        RelayProcess p;
        try {
            p = relay.start(new RelayCommand(argv.toArray(new String[0])).user("root").mergeErrors());
        } catch (RelayException e) {
            return unknown(e);
        }
        try {
            if (!p.waitFor(SECONDS, TimeUnit.SECONDS)) throw new IOException("still running");
            String line = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)).readLine();
            if (p.exitValue() != 0) throw new IOException(line);
            return line == null ? "" : line.trim();
        } catch (IOException e) {
            return unknown(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            p.destroy();
        }
    }

    private static String unknown(IOException why) {
        Log.w(DesktopCodes.TAG, "영상 해독을 정하지 못함: 새로 켜는 데스크탑은 영상을 CPU 로 푼다", why);
        return null;
    }
}
