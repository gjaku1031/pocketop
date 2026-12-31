package io.github.gjaku1031.pocketop.backup;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * 백업의 홈을 새 우분투로 옮기는 차례 (docs/avf/DESIGN.md "지금 판의 백업에서 옮겨 오기"). 안드로이드를 쓰지 않는다: 시험은 진짜 relay 에 잇는다.
 * <ol>
 * <li>끝까지 읽어 무엇을 옮길지 정하고 자리를 본다. 여기까지는 아무것도 바꾸지 않는다.</li>
 * <li>새 홈을 옆에 만든다. 끊기면 다음에 이어서 한다.</li>
 * <li>이름을 바꿔 갈아 끼운다. 쓰던 홈은 새 홈 안에 남는다.</li>
 * </ol>
 */
final class HomeImport {
    /** 폰의 저장소에 남겨 둘 자리: 우분투의 디스크는 쓰는 만큼 폰에서 자리를 차지한다 */
    private static final long SPARE = 512L << 20;
    private static final long REPORT_MS = 3_000;

    private final HomeTool ubuntu;
    private final LongSupplier phoneFree, clock;
    private final Backup.Progress progress;
    private long told;
    /** 우분투 쪽이 먼저 안 됐다고 한 까닭. 보내던 쪽은 '프로그램이 끝났다' 밖에 모른다 */
    private IOException failed;

    /**
     * @param phoneFree 폰의 빈자리 (바이트)
     * @param clock     흐른 시간 (ms)
     */
    HomeImport(HomeTool ubuntu, LongSupplier phoneFree, LongSupplier clock, Backup.Progress progress) {
        this.ubuntu = ubuntu;
        this.phoneFree = phoneFree;
        this.clock = clock;
        this.progress = progress;
    }

    /** 첫 번째 읽기. stage 는 앱 파일을 풀어 둘 폴더 */
    static ImportPlan look(Backup.Archive from, File stage, LongSupplier clock, Backup.Progress p) throws IOException {
        ImportPlan[] plan = {null};
        long[] told = {clock.getAsLong()};
        from.read(tar -> plan[0] = ImportReader.read(tar, stage, (n, bytes) -> {
            if (clock.getAsLong() - told[0] < REPORT_MS) return;
            told[0] = clock.getAsLong();
            p.on(Texts.get(R.string.import_looking, n, Backup.mb(bytes)));
        }));
        // 비밀번호로 잠그지 않은 백업은 누가 고쳤는지 알 수 없다: 꾸러미의 서명을 믿을 키는 거기서 가져오지 않는다
        if (!from.sealed()) {
            for (AptSource s : plan[0].sources) plan[0].keyless.add(s.address());
            plan[0].sources.clear();
        }
        return plan[0];
    }

    /**
     * 옮겨서 갈아 끼운다.
     *
     * @return 쓰던 홈을 둔 폴더의 이름. 막 깐 그대로라 두지 않았으면 null
     * @throws IOException 안 됐다. 쓰던 홈은 그대로다. 바꾸는 가운데 끊겨 그렇지 않을 수 있으면 글이 그렇다고 말한다 ({@link HomeTool#swap})
     */
    String run(Backup.Archive from, ImportPlan plan) throws IOException {
        JSONObject at = ubuntu.start(from.id(), plan.bytes);
        long done = at.optLong("done"), need = at.optLong("need") + SPARE, free = phoneFree.getAsLong();
        if (free < need) throw new ShownFailure(() -> Texts.get(R.string.backup_no_room, need >> 20, free >> 20));
        if (done > 0) Log.i(Backup.TAG, "앞에서 " + done + "개까지 옮겼다: 이어서 한다");
        HomeSender to = new HomeSender(plan, new HomeSender.Target() {
            @Override public java.io.OutputStream open() throws IOException { return ubuntu.open(); }
            @Override public void saved(long items) throws IOException { ubuntu.saved(items); }
            // 까닭은 stop 이 끊기 전에 읽는다
            @Override public void stop() { failed = ubuntu.why(null); ubuntu.stop(); }
        }, clock);
        try {
            from.read(tar -> to.send(tar, done, (n, bytes) -> {
                if (clock.getAsLong() - told < REPORT_MS) return;
                told = clock.getAsLong();
                progress.on(Texts.get(R.string.import_moving, Math.min(99, plan.items == 0 ? 0 : n * 100 / plan.items), n));
            }));
        } catch (IOException e) {
            if (failed == null) throw e;
            failed.addSuppressed(e);
            throw failed;
        }
        progress.on(Texts.get(R.string.import_swapping));
        return ubuntu.swap();
    }

    interface After<T> { T run() throws IOException; }

    /**
     * 홈을 바꾼 뒤의 일. 안 되면 그 까닭에 더해, 홈은 이미 바뀌었다는 것과 쓰던 홈의 자리를 말한다.
     *
     * @param kept {@link #run} 의 답
     */
    static <T> T after(String kept, After<T> rest) throws IOException {
        try {
            return rest.run();
        } catch (IOException | RuntimeException e) {
            throw new ShownFailure(() -> kept == null ? Texts.get(R.string.import_app_failed, FailureText.text(e))
                    : Texts.get(R.string.import_app_failed_kept, "~/" + kept, FailureText.text(e)), e);
        }
    }

    /** 이미 깔려 있는 꾸러미를 목록에서 뺀다: 결과와 허용 창에는 정말 깔 것만 보인다. 알아내지 못하면 그대로 둔다 (까는 쪽이 지나간다) */
    void trim(ImportPlan plan) {
        try {
            if (plan.packages != null) plan.packages = ubuntu.absent(plan.packages);
            plan.basics.retainAll(ubuntu.absent(plan.basics));
            plan.bundled.retainAll(ubuntu.absent(plan.bundled));
        } catch (IOException e) {
            Log.w(Backup.TAG, "깔려 있는 꾸러미를 알아내지 못함", e);
        }
    }

    /** 없으면 홈의 저장소와 스크립트가 바로 멎는 것만 바로 깐다. 우분투의 저장소에 있는 작은 것이라 묻지 않는다. 못 깔아도 가져오기는 됐다 */
    void basics(List<String> names) {
        if (names.isEmpty()) return;
        progress.on(Texts.get(R.string.import_basics, String.join(", ", names)));
        try {
            ubuntu.install(new JSONObject(java.util.Map.of("packages", new org.json.JSONArray(names), "sources", new org.json.JSONArray())), null);
        } catch (IOException e) {
            Log.w(Backup.TAG, "기본 도구를 깔지 못함: 결과 화면의 단추로 다시 한다", e);
        }
    }
}
