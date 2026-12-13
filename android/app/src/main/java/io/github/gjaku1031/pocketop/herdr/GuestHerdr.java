package io.github.gjaku1031.pocketop.herdr;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 게스트에서 herdr 를 쓸 준비 (ADR-0029 결정 1·5, #332). 앱이 준비해 주던 홈에서만 한다: 새 우분투의 홈은 건드리지 않는다
 * ({@link LinuxRuntime#herdrHome}, #144). 세션이 처음 붙을 때·우분투가 새로 깔렸을 때 하고, 할 것이 없으면 파일을 읽기만 한다:
 * <ol>
 * <li>게스트 ~/.local/bin/herdr 가 없으면 GitHub 릴리스 최신 안정판을 받는다 ({@link HerdrGuestText#RELEASE_URL}). 있으면 그대로:
 *     올리기는 사용자가 {@code herdr update} 로 한다.</li>
 * <li>~/.config/herdr/config.toml 에 {@code [ui.toast] delivery = "terminal"} 이 없으면 그 줄만 넣는다 (폰 알림, {@link HerdrGuestText#withTerminalToast}).</li>
 * <li>~/.ssh/config 에 예전 Deck 이 쓰던 머신 블록이 있으면 그 블록만 지운다. ssh 는 사용자의 설정 그대로다.</li>
 * <li>~/.bashrc 끝의 Deck 블록: 셸이 뜰 때마다 ~/.ssh/config 의 Host 이름마다 alias 를 만든다 ({@link HerdrGuestText#withAliasBlock}).</li>
 * </ol>
 * 막히는 일이라 메인 스레드 밖에서 부른다. 실패는 예외로 던진다 (부른 쪽은 로그로만).
 */
public final class GuestHerdr {
    public static final String TAG = "DeckHerdr";
    private static final int CONNECT_MS = 20_000, READ_MS = 30_000;

    private GuestHerdr() { }

    /**
     * 머신 붙기를 확장에 넘긴다 (#144): ~/.bashrc 의 우리 블록을 뺀다. 그 블록이 쓰던 홈의 표시라 ({@link LinuxRuntime#herdrHome}) 앱의 준비,
     * 머신에 로그인해 보는 일, MCP 명령이 함께 멎는다. 게스트의 deck-herdr 들은 앱이 다음에 뜰 때 치운다: 지금 붙어 있는 herdr 가 쓰고 있다.
     */
    public static synchronized void withdraw() throws IOException {
        rewrite(new File(LinuxRuntime.hostHome(), ".bashrc"), HerdrGuestText::withoutAliasBlock, false, "머신 붙기를 확장에 넘김: ~/.bashrc 의 Pocketop 블록을 지움");
    }

    public static synchronized void prepare() throws IOException {
        if (LinuxRuntime.context() == null || !LinuxRuntime.available())
            throw new IOException("우분투가 아직 설치되지 않았어요. 설정 > 우분투에서 설치해 주세요");
        if (!LinuxRuntime.herdrHome()) return;
        File home = new File(LinuxRuntime.hostHome());
        rewrite(new File(home, ".config/herdr/config.toml"), HerdrGuestText::withTerminalToast, false, "herdr 설정에 터미널 알림 줄을 넣음");
        File ssh = new File(home, ".ssh/config");
        if (ssh.isFile()) rewrite(ssh, HerdrGuestText::withoutOldSshBlock, true, "~/.ssh/config 의 예전 Pocketop 블록을 지움");
        rewrite(new File(home, ".bashrc"), HerdrGuestText::withAliasBlock, false, "~/.bashrc 에 herdr alias 블록을 씀");
        // 받기는 마지막: 망이 없어 실패해도 위 글 고치기는 해 둔다
        ensureBinary(new File(home, ".local/bin/herdr"));
    }

    /** 글 파일을 고친다 (없으면 빈 글로 본다). 같으면 쓰지 않는다. 옆 이름에 쓴 뒤 바꿔 넣는다 (반쯤 쓴 파일을 남기지 않게) */
    private static void rewrite(File f, java.util.function.UnaryOperator<String> edit, boolean ownerOnly, @NotShown("로그") String log) throws IOException {
        String old = f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
        String now = edit.apply(old);
        if (now.equals(old)) return;
        File dir = f.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("우분투의 " + dir.getName() + " 폴더를 만들지 못했어요");
        File tmp = new File(dir, "." + f.getName() + ".deck");
        Files.write(tmp.toPath(), now.getBytes(StandardCharsets.UTF_8));
        if (ownerOnly) {   // ssh 는 남이 쓸 수 있는 설정 파일을 거부한다: 0600
            tmp.setReadable(false, false); tmp.setReadable(true, true);
            tmp.setWritable(false, false); tmp.setWritable(true, true);
        }
        if (!tmp.renameTo(f)) throw new IOException("우분투의 " + f.getName() + " 를 고치지 못했어요");
        Log.i(TAG, log);
    }

    // ================= herdr 실행 파일 =================
    private static void ensureBinary(File dest) throws IOException {
        if (dest.isFile() && dest.canExecute()) return;
        File dir = dest.getParentFile(), tmp = new File(dir, ".herdr.deck");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("우분투의 ~/.local/bin 폴더를 만들지 못했어요");
        Log.i(TAG, "게스트에 herdr 가 없어 받음: " + HerdrGuestText.RELEASE_URL);
        try {
            download(HerdrGuestText.RELEASE_URL, tmp);
            if (!tmp.setExecutable(true, false)) throw new IOException("받은 herdr 에 실행 권한을 주지 못했어요");
            if (!tmp.renameTo(dest)) throw new IOException("우분투의 ~/.local/bin/herdr 를 넣지 못했어요");
            Log.i(TAG, "게스트 herdr 넣음 (" + dest.length() + "바이트)");
        } finally {
            if (tmp.exists() && !tmp.delete()) Log.w(TAG, "임시 파일을 지우지 못함: " + tmp);
        }
    }

    /** 주소의 파일을 to 에 (GitHub 릴리스는 다른 호스트로 넘긴다: HttpURLConnection 이 https 끼리는 따라간다) */
    private static void download(String url, File to) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(CONNECT_MS);
        h.setReadTimeout(READ_MS);
        h.setInstanceFollowRedirects(true);
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new IOException("herdr 를 받지 못했어요 (GitHub 응답 " + code + ")");
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(to)) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
        } finally {
            h.disconnect();
        }
    }
}
