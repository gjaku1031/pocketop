package io.github.gjaku1031.pocketop.camera;

import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructTimeval;
import android.util.Log;

import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.media.BlockReasons;
import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * 게스트 웹캠의 앱 쪽: 파일 소켓 {@code files/.wayland-rt/camera.sock} = 게스트 {@code /run/pocketop/camera.sock}.
 * 게스트 훅의 가짜 V4L2 장치(tools/hook-build/pocketop/camera.c)가 장치를 한 번 열 때마다 연결 하나로 붙는다. 규약은 그 파일 머리말:
 * <ul>
 * <li>{@code open <프로그램>} → {@code size <가로> <세로>}: 설정 {@code PocketopSettings.CAMERA_ORIENTATION} 의 크기 하나.</li>
 * <li>{@code on} → {@code ok} 뒤 프레임(머리 16바이트 + I420). 카메라는 여기서만 켠다.
 *     다른 연결이 찍는 중이면 {@code busy}(게스트 EBUSY), 권한이 없으면 {@code denied}(게스트 EACCES)와 폰 권한 창.
 *     카메라 고르기가 '끄기' 면 권한을 보지 않고 켜서 검은 프레임을 보낸다 (사용자 12-06).</li>
 * <li>{@code off} → 카메라를 끄고 끝 머리(크기 0). 연결이 끊겨도 끈다.</li>
 * </ul>
 * 메인 프로세스({@code PocketopService})에서 돈다: '사용 중'({@link MediaInUse})이 메인 프로세스 값이다.
 * 폴더가 앱 전용(0700)이라 Pocketop 의 uid 만 붙지만 붙은 쪽 uid 를 한 번 더 본다 ({@code command.CommandSocket} 과 같다).
 */
public final class CameraFeed {
    static final String TAG = "PocketopCamera";
    /** 앱 files/.wayland-rt 안 이름 */
    static final String SOCKET = "camera.sock";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다 (get 이 getApplicationContext 로 바꿔 넣는다)
    private static CameraFeed instance;

    /**
     * 프로세스에 하나인 카메라 소켓 주인을 얻는다. 처음 부르면 만든다 (앱 Context 만 쥔다).
     *
     * @param c 아무 Context
     * @return 프로세스에 하나인 것
     */
    public static synchronized CameraFeed get(Context c) {
        if (instance == null) instance = new CameraFeed(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private Thread thread;
    /** 묶은 소켓. 닫히면 듣는 소켓의 파일 설명자도 닫히므로 쥐고 있는다 */
    private LocalSocket bound;
    /** 지금 찍는 연결 (한 번에 하나) */
    private Conn owner;
    private String lastDenied;
    /** 권한이 없어 STREAMON 을 거절하고 막힘 까닭 '카메라 권한 없음' 을 켠 연결들: 다 끝나거나 권한이 오면 그 까닭을 끈다 */
    private final java.util.Set<Conn> denied = new java.util.HashSet<>();

    private CameraFeed(Context app) {
        this.app = app;
        // 권한 답이 왔다: 권한이 없어 막혔던 카메라가 다시 해 본다 (끄기에서 카메라로 바꿨을 때).
        // 받았으면 거절된 연결이 건 '카메라 권한 없음' 도 지운다 (게스트는 다시 STREAMON 해야 켜진다)
        MediaPermission.addObserver(() -> {
            CameraSession s = session();
            if (s != null) s.retry();
            if (MediaPermission.granted(app, MediaInUse.Kind.CAMERA)) clearDenied(null);
        });
    }

    private synchronized CameraSession session() { return owner == null ? null : owner.session; }

    /**
     * 거절된 연결 c 가 켠 '카메라 권한 없음' 을 끈다 (c 가 null 이면 모두). 다른 거절된 연결이 남았으면 그대로 둔다.
     * 찍는 세션의 까닭은 세션이 제 자리로 따로 켜고 끈다. 리뷰 지적: 세션이 없으니 연결이 끝나도 아무도 지우지 않았다
     */
    private void clearDenied(Conn c) {
        synchronized (this) {
            if (c == null) denied.clear();
            else if (!denied.remove(c)) return;
            if (!denied.isEmpty()) return;
        }
        MediaInUse.unblock(BlockReasons.Source.CAMERA_DENIED);
    }

    /**
     * 고른 카메라나 가로·세로가 바뀌었다 (폰 타일·명령·디버그가 설정 반영 표 {@code settings.SettingEffects} 를 거쳐 부른다, 설정은 이미 바뀐 뒤): 찍는 중이면 바로 바꾼다. 아니면 다음에 켤 때 읽는다.
     * 가로·세로는 장치 크기를 바꾸지 않고 프레임 안에 넣는다 ({@code CameraSession}); 다음에 장치를 열 때는 그 방향의 크기를 알린다
     */
    public void choiceChanged() {
        CameraSession s = session();
        if (s != null) s.reselect();
    }

    /** 카메라 소켓을 열고 받는 스레드를 띄운다 (메인 프로세스, {@code PocketopService}). 두 번째부터는 아무것도 하지 않는다. */
    public synchronized void start() {
        if (thread != null) return;
        thread = new Thread(this::serve, "pocketop-camera-accept");
        thread.setDaemon(true);
        thread.start();
    }

    private void serve() {
        // 게스트 /run/pocketop 이 묶이는 앱 폴더 (마이크 mic.fifo 와 같은 자리)
        File path = io.github.gjaku1031.pocketop.guest.LinuxRuntime.guestRun(SOCKET);
        LocalServerSocket listen;
        try {
            File dir = path.getParentFile();
            if (dir != null) dir.mkdirs();
            // 지난 프로세스가 남긴 소켓 파일: 듣는 쪽이 없으니 지우고 새로 묶는다 (프로세스에 서버는 하나)
            if (path.exists() && !path.delete()) throw new IOException("옛 소켓 파일을 지우지 못함");
            LocalSocket s = bound = new LocalSocket(LocalSocket.SOCKET_STREAM);
            s.bind(new LocalSocketAddress(path.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            listen = new LocalServerSocket(s.getFileDescriptor());
        } catch (IOException e) {
            Log.e(TAG, path + " 소켓을 열지 못함: 게스트 웹캠 장치가 열리지 않는다", e);
            return;
        }
        Log.i(TAG, path + " 열림 (게스트 /run/pocketop/camera.sock, 웹캠 /dev/video0)");
        while (true) {
            LocalSocket s;
            try {
                s = listen.accept();
            } catch (IOException e) {
                // 받기가 계속 실패하면(소켓이 망가짐 등) 바로 다시 돌지 않게 잠깐 쉰다: 로그와 CPU 가 넘치지 않게 (GuestSocket 과 같다)
                Log.w(TAG, "받기 실패: 1초 쉼", e);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                continue;
            }
            Thread t = new Thread(new Conn(s)::run, "pocketop-camera-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    /** 찍을 차례를 잡는다. 다른 연결이 찍는 중이면 false */
    private synchronized boolean claim(Conn c) {
        if (owner != null && owner != c) return false;
        owner = c;
        return true;
    }

    private synchronized void release(Conn c) { if (owner == c) owner = null; }

    /**
     * 상태 한 줄 (디버그 gui "camera status"). 프레임을 꺼내는 길은 두지 않는다 (사용자 결정).
     * headline = 머리줄 module 의 카메라·마이크 글 (폰 관문이 읽는 '머리줄 [...]' 안)
     *
     * @param headline 머리줄의 카메라·마이크 글 (폰 관문이 읽는 '머리줄 [...]' 안)
     * @return 상태 한 줄과 고를 목록
     */
    @NotShown("디버그 답")
    public static String status(String headline) {
        CameraFeed f;
        synchronized (CameraFeed.class) { f = instance; }
        if (f == null) return "카메라: 소켓이 열리지 않음 (PocketopService 가 뜨기 전)";
        Conn o;
        String denied;
        synchronized (f) { o = f.owner; denied = f.lastDenied; }
        String perm = MediaPermission.granted(f.app, MediaInUse.Kind.CAMERA) ? "권한 있음" : "권한 없음";
        CameraChoice c = CameraChoice.read(f.app);
        List<CameraList.Entry> list = CameraChoice.entries(f.app);
        String choice = CameraList.label(c.key, list) + " [" + c.key + "]·" + (c.portrait ? "세로" : "가로");
        StringBuilder sb = new StringBuilder();
        if (o == null) sb.append("카메라: 꺼짐, ").append(perm).append(", 설정 ").append(choice).append(denied != null ? ", 마지막 거절 " + denied : "");
        else {
            CameraSession s = o.session;
            sb.append("카메라: 켜짐 · ").append(o.prog).append(", ").append(perm).append(", 설정 ").append(choice).append(", ")
                    .append(s == null ? "여는 중" : s.status());
        }
        sb.append(", 머리줄 [").append(headline).append("]");
        for (int i = 0; i < list.size(); i++) {
            CameraList.Entry e = list.get(i);
            sb.append("\n").append(e.key.equals(c.key) ? "* " : "  ").append(i + 1).append(". ").append(e.label).append(" [").append(e.key)
                    .append(e.cam != null ? ", id " + e.cam.id : "").append("]");
        }
        return sb.toString();
    }

    /**
     * 디버그 {@code gui "camera use <번호|off>"}: 카메라 고르기 (설정 cameraFacing, 찍는 중이면 바로). 번호는 {@code gui "camera status"} 목록.
     * 메인 프로세스에서 부른다. 답
     *
     * @param c   아무 Context
     * @param arg 목록의 번호 (1 부터) 또는 off·끄기
     * @return 답 한 줄
     */
    @NotShown("디버그 답")
    public static String use(Context c, String arg) {
        List<CameraList.Entry> list = CameraChoice.entries(c);
        String v = arg == null ? "" : arg.trim();
        String key = null;
        if (v.equalsIgnoreCase(CameraList.OFF) || v.equals("끄기")) key = CameraList.OFF;
        else if (v.matches("\\d{1,3}")) {
            int n = Integer.parseInt(v);
            if (n >= 1 && n <= list.size()) key = list.get(n - 1).key;
        }
        if (key == null) return "쓰는 법: camera use <번호|off> (번호는 gui \"camera status\" 목록)";
        io.github.gjaku1031.pocketop.settings.PocketopSettings ps = new io.github.gjaku1031.pocketop.settings.PocketopSettings(c);
        // 꺼진 카메라는 여기서 켜지 않는다: 켜기는 명령 camera on(폰 허용)이나 폰 화면 (AskToTurnOn 의 규칙, 보안 리뷰 cmd-more). 끄기와 켜진 것끼리 바꾸기는 된다
        if (io.github.gjaku1031.pocketop.settings.AskToTurnOn.held("pocketop", io.github.gjaku1031.pocketop.settings.PocketopSettings.CAMERA_FACING, key,
                java.util.Map.of(io.github.gjaku1031.pocketop.settings.PocketopSettings.CAMERA_FACING, ps.getString(io.github.gjaku1031.pocketop.settings.PocketopSettings.CAMERA_FACING))))
            return "꺼진 카메라는 여기서 켜지 않음: pocketop camera on (폰 허용) 또는 폰 화면의 카메라 타일";
        ps.setString(io.github.gjaku1031.pocketop.settings.PocketopSettings.CAMERA_FACING, key);
        io.github.gjaku1031.pocketop.settings.SettingEffects.of(c).changed(io.github.gjaku1031.pocketop.settings.PocketopSettings.CAMERA_FACING);   // 설정 반영 표: 찍는 중이면 바로, 폰 타일 부제도
        Log.i(TAG, "고름: " + io.github.gjaku1031.pocketop.log.Masked.of(CameraList.label(key, list)) + " [" + key + "]");
        return "카메라 고름: " + CameraList.label(key, list) + (get(c).session() != null ? " (바로)" : " (다음에 켤 때부터)");
    }

    /** 게스트 장치 하나 (열 때부터 닫을 때까지 연결 하나) */
    private final class Conn {
        final LocalSocket socket;
        String prog = "?";
        int w, h;
        volatile CameraSession session;
        ParcelFileDescriptor fd;

        Conn(LocalSocket socket) { this.socket = socket; }

        void run() {
            try (LocalSocket s = socket) {
                int uid = s.getPeerCredentials().getUid();
                if (uid != android.os.Process.myUid()) {
                    Log.w(TAG, "다른 uid(" + uid + ")의 연결을 끊음");
                    return;
                }
                InputStream in = s.getInputStream();
                OutputStream out = s.getOutputStream();
                String line;
                while ((line = CameraProtocol.readLine(in)) != null) {
                    String program = CameraProtocol.openProgram(line);
                    if (program != null) {
                        prog = program;
                        CameraChoice c = CameraChoice.read(app);
                        w = c.width();
                        h = c.height();
                        CameraProtocol.answer(out, CameraProtocol.size(w, h));
                    } else if (line.equals("on") && w > 0) {
                        CameraProtocol.answer(out, on());
                    } else if (line.equals("off")) {
                        off();
                        // 스트림 끝 머리: 크기 0 (훅이 여기까지 받고 STREAMOFF 를 마친다)
                        out.write(CameraProtocol.endHead(w, h));
                    } else {
                        Log.w(TAG, "모르는 요청: " + (line.length() > 40 ? line.substring(0, 40) : line));
                        break;
                    }
                }
            } catch (IOException e) {
                // 게스트가 닫음·끊김·onGone 의 shutdownInput: 아래에서 정리
            } finally {
                off();
                clearDenied(this);
            }
        }

        /** STREAMON 의 답. ok 면 카메라를 켠 뒤다 (프레임은 그 뒤로) */
        private String on() {
            if (session != null) return "ok";
            CameraChoice c = CameraChoice.read(app);
            if (!c.off() && !MediaPermission.granted(app, MediaInUse.Kind.CAMERA)) {
                Log.w(TAG, prog + " 가 카메라를 켜려 했지만 권한이 없음: 폰에 권한 창");
                MediaInUse.block(BlockReasons.Source.CAMERA_DENIED, BlockReasons.Grade.PERMISSION, BlockReasons.permission(MediaInUse.Kind.CAMERA));
                synchronized (CameraFeed.this) { lastDenied = prog; denied.add(this); }
                MediaPermission.request(app);
                return "denied";
            }
            if (!claim(this)) {
                Log.w(TAG, prog + " 의 켜기를 거절: 다른 장치가 찍는 중 (게스트 EBUSY)");
                return "busy";
            }
            try {
                fd = ParcelFileDescriptor.dup(socket.getFileDescriptor());
            } catch (IOException e) {
                Log.w(TAG, "게스트 소켓을 쓸 수 없음", e);
                release(this);
                return "denied";
            }
            try {
                // 게스트가 멈춰 읽지 않으면 보내기가 끝없이 막혀 카메라 스레드가 서지 않게: 2초 넘으면 끊긴 것으로
                Os.setsockoptTimeval(fd.getFileDescriptor(), OsConstants.SOL_SOCKET, OsConstants.SO_SNDTIMEO, StructTimeval.fromMillis(2000));
            } catch (ErrnoException e) {
                Log.w(TAG, "게스트 소켓의 보내기 시간 한도를 걸지 못함", e);
            }
            // 화면이 꺼져 있어도 카메라를 쓸 수 있게 포그라운드 서비스를 다시 건다 (마이크와 같은 길)
            io.github.gjaku1031.pocketop.media.MediaHost.opening(app);
            Log.i(TAG, "켬: " + prog + " 가 " + w + "x" + h + " 를 엶 (" + c.key + ")");
            CameraSession s = new CameraSession(app, c.portrait, w, h, fd.getFd(), prog, this::gone);
            session = s;
            // 권한을 받은 뒤의 켜기: 앞서 거절된 연결이 켠 권한 없음은 더 맞지 않다 ('끄기' 로 켠 것이면 권한은 여전히 없다).
            // 권한 요청 결과 callback 으로만 풀면 모자란다: 사용자가 설정 앱에서 권한을 켜면 Pocketop 에는 callback 이 오지 않는다
            if (MediaPermission.granted(app, MediaInUse.Kind.CAMERA)) clearDenied(null);
            // 머리줄 '카메라 사용 중 · chrome' 또는 '카메라 꺼짐 · chrome' 은 세션이 고른 것을 보고 적는다
            s.start();
            return "ok";
        }

        /** 카메라를 끈다 (여러 번 불러도 된다) */
        private void off() {
            CameraSession s = session;
            if (s == null) return;
            ParcelFileDescriptor f = fd;
            // fd 는 카메라 스레드가 마지막 보내기를 마친 뒤 그 스레드에서 닫는다 (기다림이 시간 초과여도)
            s.close(() -> { try { f.close(); } catch (IOException e) { Log.w(TAG, "게스트 소켓 사본 닫기 실패", e); } });
            session = null;
            fd = null;
            release(this);
            MediaInUse.set(MediaInUse.Kind.CAMERA, false);
            MediaInUse.unblock(BlockReasons.Source.CAMERA_SESSION);
            MediaInUse.note(MediaInUse.Kind.CAMERA, null);
            Log.i(TAG, "끔: " + prog);
        }

        /** 게스트로 보내기가 끊겼다 (카메라 스레드에서): 읽기를 끊어 run 이 정리하게 한다 */
        private void gone() {
            try { socket.shutdownInput(); } catch (IOException e) { Log.w(TAG, "게스트 소켓 끊기 실패", e); }
        }
    }
}
