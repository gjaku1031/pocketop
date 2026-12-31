package io.github.gjaku1031.pocketop.backup;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collection;
import java.util.function.Consumer;

/** 마지막 가져오기의 결과를 앱에 남기고, 거기 적힌 꾸러미를 깐다. 이 폰의 사실이라 백업에 담지 않는다 */
public final class ImportResults {
    private static final String FILE = "import-result.json", UNSEEN = "import-result.unseen";

    private final Context c;

    /**
     * 만든다. 값을 쥐지 않으므로 여럿이어도 된다.
     *
     * @param c 아무 Context
     */
    public ImportResults(Context c) { this.c = c; }

    private File file(String name) { return new File(c.getFilesDir(), name); }

    /**
     * 마지막 가져오기의 결과. 디스크를 읽는다.
     *
     * @return 결과. 가져온 적이 없으면 null
     */
    public ImportReport last() {
        try {
            return file(FILE).isFile() ? new ImportReport(new JSONObject(new String(Files.readAllBytes(file(FILE).toPath()), StandardCharsets.UTF_8))) : null;
        } catch (IOException | JSONException e) {
            Log.w(Backup.TAG, "가져오기의 결과를 읽지 못함", e);
            return null;
        }
    }

    void save(ImportReport r, boolean unseen) throws IOException {
        File part = file(FILE + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(r.json().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!part.renameTo(file(FILE))) throw new IOException("결과를 적지 못함");
        if (unseen) new FileOutputStream(file(UNSEEN)).close();
    }

    /**
     * 아직 보이지 않은 결과가 있는지. 한 번만 참이다.
     *
     * @return 있었으면 참
     */
    public boolean takeUnseen() { return file(UNSEEN).delete(); }

    /**
     * 결과에 적힌 꾸러미를 깐다. 오래 걸린다: 뒷 스레드에서. 다시 불러도 된다 (깔린 것은 지나간다).
     *
     * @param r        사람이 본 결과
     * @param skip     더하지 않을 저장소의 주소
     * @param progress 진행 한 줄
     * @return 깐 뒤의 결과
     * @throws IOException 받지 못했거나 깔지 못했다. 다시 하면 된다
     */
    public ImportReport install(ImportReport r, Collection<String> skip, Consumer<String> progress) throws IOException {
        if (!GuestWork.PROCESS.take(R.string.cmd_import_packages_title)) throw new ShownFailure(() -> Texts.get(R.string.ubuntu_work_busy, GuestWork.PROCESS.now()));
        android.os.PowerManager.WakeLock awake = Backup.awake(c, "packages");
        try {
            HomeTool ubuntu = AvfGuestBackup.ubuntu(progress);
            JSONObject done = ubuntu.install(r.want(skip), step -> {
                String at = step.optString("step");
                if (at.equals("sources")) progress.accept(Texts.get(R.string.import_step_sources));
                else if (!at.isEmpty()) progress.accept(Texts.get(at.equals("download") ? R.string.import_step_download : R.string.import_step_install, step.optInt("percent")));
            });
            ImportReport now = r.installed(done, skip);
            save(now, false);
            writeNote(now);
            return now;
        } finally {
            awake.release();
            GuestWork.PROCESS.free();
        }
    }

    /** 같은 글을 홈에도 둔다. 못 둬도 화면과 명령에는 있다 */
    static void writeNote(ImportReport r) {
        try {
            Guest.get().write("/home/ubuntu/" + r.folder() + "/" + ImportReport.FILE, r.text(true).getBytes(StandardCharsets.UTF_8));   // ubuntu 로 쓴다
        } catch (IOException e) {
            Log.w(Backup.TAG, "결과를 홈에 적지 못함", e);
        }
    }
}
