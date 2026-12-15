package io.github.gjaku1031.pocketop.guest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * 도는 설치 일의 기록 (#17, files/guest-install.job). 일이 끝나면(실패·멈춤 포함) 지우므로, 남아 있으면 프로세스가 일 도중에 죽은 것이다:
 * 다음에 뜬 앱이 이어서 하거나, 쓰던 우분투를 바꾸기 전이면 끊겼다고 알린다 ({@link GuestInstall#resume}). 스스로 앱을 죽이는 일이 끝없이 되풀이되지 않게 시도한 수를 함께 적는다
 */
record JobRecord(GuestInstall.Job job, boolean keepHome, int tries) {
    static final int MAX_TRIES = 3;

    static File file(File files) { return new File(files, "guest-install.job"); }

    void write(File files) throws IOException {
        File tmp = new File(files, "guest-install.job.new");
        Files.write(tmp.toPath(), (job + " " + keepHome + " " + tries).getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), file(files).toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** 남은 기록. 없거나 읽을 수 없으면 null */
    static JobRecord read(File files) {
        try {
            if (!file(files).isFile()) return null;
            String[] w = new String(Files.readAllBytes(file(files).toPath()), StandardCharsets.UTF_8).trim().split(" ");
            // 홈을 지우는 쪽은 또렷이 적혀 있을 때만
            return new JobRecord(GuestInstall.Job.valueOf(w[0]), !"false".equals(w[1]), Integer.parseInt(w[2]));
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("PocketopGuestInstall", "도는 일의 기록을 읽지 못함", e);
            return null;
        }
    }

    static void clear(File files) {
        try {
            Files.deleteIfExists(file(files).toPath());
        } catch (IOException e) {
            android.util.Log.w("PocketopGuestInstall", "도는 일의 기록을 지우지 못함", e);
        }
    }
}
