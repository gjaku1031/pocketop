package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayProcess;

import java.io.IOException;
import java.io.OutputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 게스트의 프로그램이 앱을 부르는 문들 ({@link Guest#listen}) 과 거기서 쓰는 비밀({@link Guest#secret}). 게스트의 {@code /run/pocketop} 은 켤 때마다
 * 비어 있으므로, 가상 머신이 켜질 때마다 비밀을 먼저 두고 문을 연다. 꺼져 있는 동안에는 붙어 보지 않는다.
 */
final class GuestDoors {
    private static final String TAG = "PocketopGuest";
    /** 문마다 미리 걸어 두는 빈 연결 */
    private static final int SPARE = 2;
    /** 문마다 동시에 맡는 부름. 폰의 허용을 기다리는 명령은 몇 분씩 자리를 쥔다 */
    private static final int MOST = 32;
    /** 비밀을 두지 못했을 때 다시 해 보는 틈 (ms). 설치 중에는 게스트의 relay 가 한 번 새로 뜬다 */
    private static final long AGAIN_MS = 1000;
    private static final int PUT_SECONDS = 10;
    /** 틀에 싸지 않는 이름: 카메라의 장은 네이티브가 소켓에 바로 쓴다 ({@link GuestStream#duplicate}). 한쪽만 끝내는 일은 없다 */
    private static final Set<String> BARE = Set.of("camera");
    /** 우리 프로그램을 돌리는 사용자만 읽는다. 읽는 쪽이 반만 쓴 것을 보지 않게 다 쓴 뒤 이름을 바꾼다 */
    private static final String PUT = "umask 077; cat > \"$1.new\" && chown 1000:1000 \"$1.new\" && mv -f \"$1.new\" \"$1\"";

    private final GuestLine line;
    /** 아래는 모두 이 스레드에서만 만진다 */
    private final ScheduledExecutorService keeper = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "pocketop-doors");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, RelayCalls> doors = new LinkedHashMap<>();
    private final Map<String, byte[]> secrets = new LinkedHashMap<>(), unsent = new LinkedHashMap<>();
    private boolean watching, open;
    /** 연 것을 기록에 적은 문의 수 */
    private int told;
    /** unsent 를 채운 때의 {@link GuestLine#boots} */
    private int boot;

    GuestDoors(GuestLine line) { this.line = line; }

    /** {@link Guest#listen} */
    void listen(String tag, String name, GuestStream.Handler handler) {
        RelayCalls calls = new RelayCalls(line, Map.of(name, (link, uid) -> {
            try {
                handler.handle(new RelayStream(link));
            } catch (IOException e) {
                Log.i(tag, "연결 끝", e);
            }
        }), SPARE, MOST, !BARE.contains(name));
        keeper.execute(() -> {
            doors.put(name, calls);
            look();
        });
    }

    /** {@link Guest#secret}. 켜져 있지 않으면 켜질 때 둔다 */
    void secret(String name, byte[] data) {
        keeper.execute(() -> {
            secrets.put(name, data);
            unsent.put(name, data);
            look();
        });
    }

    /** 켜졌으면 비밀을 두고 문을 열고, 꺼졌으면 닫는다 */
    private void look() {
        if (!watching) {
            watching = true;
            line.observe(() -> keeper.execute(this::look));
        }
        if (!line.up()) {
            if (open) for (RelayCalls c : doors.values()) c.stop();
            open = false;
            told = 0;
            return;
        }
        if (boot != line.boots()) {
            boot = line.boots();
            unsent.putAll(secrets);
        }
        try {
            for (var i = unsent.entrySet().iterator(); i.hasNext(); i.remove()) {
                Map.Entry<String, byte[]> e = i.next();
                put(e.getKey(), e.getValue());
            }
        } catch (IOException e) {
            Log.w(TAG, "비밀을 두지 못함: 다시 해 봄", e);
            keeper.schedule(this::look, AGAIN_MS, TimeUnit.MILLISECONDS);
            return;
        }
        if (told != doors.size()) Log.i(TAG, "게스트의 부름을 받음: " + doors.keySet());
        told = doors.size();
        open = true;
        for (RelayCalls c : doors.values()) c.start();   // 이미 연 것은 그대로다
    }

    private void put(String name, byte[] data) throws IOException {
        RelayProcess p = new Relay(line).start(new RelayCommand("sh", "-c", PUT, "sh", Guest.RUN + "/" + name).user("root").mergeErrors());
        try (OutputStream in = p.getOutputStream()) {
            in.write(data);
        }
        try {
            if (!p.waitFor(PUT_SECONDS, TimeUnit.SECONDS) || p.exitValue() != 0) throw new IOException(name + ": not written");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            p.hangUp();
        }
    }
}
