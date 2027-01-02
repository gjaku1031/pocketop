package io.github.gjaku1031.pocketop.gui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 영상 해독 프로세스({@link VideoService})의 지금.
 *
 * @param codecs 이 데스크탑이 쓰는 코덱 (사이를 띄운 글)
 * @param recent 요즘의 해독기와 인코더, 새것부터 줄마다 하나: {@code now|ended|making|made <꼴> <너비>x<높이> chip|cpu <이름> <낸 장>}. 뒤의 둘이 인코더다
 */
public record VideoNow(String codecs, String recent) {
    /** 이만큼 답이 없으면 돌지 않는 것으로 본다 (ms) */
    private static final int WAIT_MS = 1000;
    private static final Pattern LINE = Pattern.compile("(now|ended|making|made) (video/[\\w.-]+) (\\d{1,5}x\\d{1,5}) (chip|cpu) ([\\w.-]{1,64}) (\\d{1,10})");
    private static final Map<String, String> NAMES = Map.of("h264", "H.264", "hevc", "HEVC", "vp9", "VP9", "av1", "AV1",
            "video/avc", "H.264", "video/hevc", "HEVC", "video/x-vnd.on2.vp9", "VP9", "video/av01", "AV1");

    /**
     * 물어서 명령의 답으로 만든다. 그 프로세스를 새로 띄우지는 않는다. 뒷 스레드에서 부른다.
     *
     * @param c 아무 Context
     * @return 답. 이 데스크탑이 영상 해독을 쓰지 않거나 프로세스가 답하지 않으면 null
     */
    public static String shown(Context c) {
        VideoNow now = ask(c);
        return now == null ? null : now.text();
    }

    private static VideoNow ask(Context c) {
        Context app = c.getApplicationContext();
        CompletableFuture<VideoNow> answer = new CompletableFuture<>();
        ServiceConnection line = new ServiceConnection() {
            // 그 프로세스는 웹의 영상을 푼다: 멎어 있어도 앱의 스레드를 붙잡지 않게 묻는 스레드를 따로 둔다
            @Override public void onServiceConnected(ComponentName name, IBinder video) { new Thread(() -> answer.complete(read(video)), "pocketop-video-ask").start(); }
            @Override public void onServiceDisconnected(ComponentName name) { answer.complete(null); }
        };
        try {
            app.bindService(new Intent(app, VideoService.class), 0, Runnable::run, line);
            return answer.get(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            app.unbindService(line);
        }
    }

    private static VideoNow read(IBinder video) {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            if (!video.transact(VideoService.STATUS, data, reply, 0)) return null;
            String codecs = reply.readString(), recent = reply.readString();
            return codecs == null || codecs.isEmpty() ? null : new VideoNow(codecs, recent == null ? "" : recent);
        } catch (RemoteException e) {
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** 켠 코덱, 그다음 요즘 풀거나 만든 영상이 줄마다 하나. 모르는 꼴의 줄은 옮기지 않는다 */
    String text() {
        StringBuilder names = new StringBuilder();
        for (String c : codecs.split(" ")) if (NAMES.containsKey(c)) names.append(names.length() == 0 ? "" : ", ").append(NAMES.get(c));
        StringBuilder out = new StringBuilder(Texts.get(R.string.video_decode_codecs, names));
        if (List.of(codecs.split(" ")).contains(GuestVideo.ENCODE)) out.append('\n').append(Texts.get(R.string.video_encode_on));
        for (String l : recent.split("\n")) {
            Matcher m = LINE.matcher(l);
            if (!m.matches()) continue;
            String by = m.group(4).equals("cpu") ? Texts.get(R.string.video_decode_phone_cpu) : m.group(5);
            int line = switch (m.group(1)) {
                case "now" -> R.string.video_decode_now;
                case "ended" -> R.string.video_decode_last;
                case "making" -> R.string.video_encode_now;
                default -> R.string.video_encode_last;
            };
            out.append('\n').append(Texts.get(line,
                    NAMES.getOrDefault(m.group(2), m.group(2)), m.group(3), by, m.group(6)));
        }
        return out.toString();
    }
}
