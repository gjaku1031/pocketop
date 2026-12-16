package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 우분투를 다시 깔거나 백업에서 가져온 뒤, 깔려 있던 확장을 다시 까는 일 한 번 ({@link Extensions#again}, 규격 5.4).
 * {@link Extensions} 의 한 번에 하나 안에서 돈다 ({@link Extensions} 에서 떼어 냄, #187)
 */
final class ExtensionsBack {
    private final Extensions ext;

    private final Map<String, Records.Entry> records;
    private final Map<String, PhoneRecords.Entry> due;
    private final Map<String, Extensions.Ready> ready = new TreeMap<>();
    /** 데스크탑을 기다리는 것 · 다시 깔 수 없는 것 */
    private final Set<String> waiting = new HashSet<>(), bad = new HashSet<>();
    private final List<String> lines;
    /** 공식 목록이 내려서 뺀 것: 확인창에 보일 줄 */
    private final List<String> left = new ArrayList<>();
    /** 다시 깔기를 허용받았다 */
    private boolean allowed;

    ExtensionsBack(Extensions ext) {
        this.ext = ext;
        records = Records.read(ext.port.guestHome());
        due = ext.phone.read();
        lines = new ArrayList<>(ext.before);
    }

    Extensions.Result run() throws IOException, InterruptedException {
        due.values().removeIf(e -> !e.due());
        Fit.Ubuntu have = ext.port.device().ubuntu();
        if (have == Fit.Ubuntu.NONE) return null;
        ext.before = List.of();   // lines 에 옮겼다
        for (PhoneRecords.Entry e : due.values()) {
            if (e.ubuntu().equals("desktop") && have != Fit.Ubuntu.DESKTOP) waiting.add(e.id());
            else try { ready.put(e.id(), open(e)); } catch (BadManifestException x) {
                Log.w(Extensions.TAG, e.id() + " 의 남겨 둔 묶음이 규격에 맞지 않음", x);
                bad(e.id(), Fit.BROKEN.get());
            } catch (IOException x) { bad(e.id(), FailureText.text(x)); }
        }
        leaveWithdrawn();
        List<Extensions.Ready> order = checked();
        if (order == null) return ext.refused(Texts.get(R.string.ext_why_lost));
        if (order.isEmpty()) return bad.isEmpty() && lines.isEmpty() ? null : result(0);
        List<String> ids = order.stream().map(r -> r.candidate().id()).collect(Collectors.toList());
        Log.i(Extensions.TAG, "우분투가 바뀌어 다시 깔지 물음: " + ids);
        Outcome answer = ext.ask(Consent.again(order.stream().map(r -> ext.item(r, Map.of())).collect(Collectors.toList()), left)).outcome();
        Log.i(Extensions.TAG, "다시 깔기 → " + answer);
        if (answer == Outcome.DENIED) for (String id : ids) ext.phone.settled(List.of(id), !here(id));   // 가져온 우분투에 멀쩡히 있는 것은 고장이 아니다
        if (answer != Outcome.ALLOWED) return bad.isEmpty() && lines.isEmpty() ? null : result(0);
        allowed = true;
        ext.port.catalog(true);   // 답을 기다린 것이 몇 분일 수 있다
        return install(order);
    }

    /** 공식 목록이 내린 것을 뺀다. 망이 없으면 마지막으로 받은 목록으로 보고, 그것도 없으면 아무것도 빼지 않는다 */
    private void leaveWithdrawn() throws IOException {
        if (ready.isEmpty()) return;   // 물을 것이 없으면 망을 쓰지 않는다: 화면이 보일 때마다 온다
        Catalog.View list = ext.port.catalog(true);
        for (Extensions.Ready r : List.copyOf(ready.values())) {
            String id = r.candidate().id(), why = ext.withdrawn(list, due.get(id));
            if (why == null) continue;
            left.add(Texts.get(R.string.ext_back_withdrawn, Consent.name(r.candidate().manifest()), why.replace('\n', ' ')));
            bad(id, Texts.get(R.string.market_gone, why));
        }
    }

    private Extensions.Result install(List<Extensions.Ready> order) throws IOException, InterruptedException {
        int done = 0;
        for (Extensions.Ready r : order) {
            String id = r.candidate().id(), withdrawn = ext.withdrawn(ext.port.catalog(false), due.get(id)), missing = missing(r);
            if (withdrawn != null) {
                bad(id, Texts.get(R.string.market_gone, withdrawn));
                continue;
            }
            if (missing != null) {
                bad(id, Texts.get(R.string.ext_back_needs, missing));
                continue;
            }
            Records.Entry old = records.get(id);
            ext.work = old == null ? Extensions.Work.INSTALL : Extensions.Work.AGAIN;
            Extensions.Result one;
            try {
                one = ext.allowed(r, List.of(r), old, due.get(id).auto());
            } catch (InterruptedException e) {   // 사람이 그만뒀다: 남은 것은 다시 묻지 않는다
                bad(id, Texts.get(R.string.ext_why_cancelled));
                continue;
            } catch (Extensions.NotReceived e) {   // 바꾼 것이 없다. 나머지는 깐다
                Log.w(Extensions.TAG, id + " 의 자산을 받지 못함", e);
                bad(id, FailureText.text(e));
                continue;
            }
            if (one.done()) done++;
            else bad(id, one.title());
            lines.addAll(one.lines());
        }
        return result(done);
    }

    private Extensions.Result result(int done) {
        return bad.isEmpty() ? new Extensions.Result(true, Texts.get(R.string.ext_back_done, done), lines) : new Extensions.Result(false, Texts.get(R.string.ext_back_failed, bad.size()), lines);
    }

    /** 남겨 둔 묶음을 연다. 없거나 그 묶음이 아니면 다시 받아야 하는 것이다 */
    private Extensions.Ready open(PhoneRecords.Entry e) throws IOException {
        File dir = ext.phone.bundle(e.digest());
        if (e.digest().isEmpty() || !dir.isDirectory()) throw new ShownFailure(Texts.get(R.string.ext_back_no_bundle));
        return ext.ready(Offer.kept(Bundle.kept(dir), e), head -> {
            if (!head.id().equals(e.id()) || !head.version().equals(e.version())) throw new ShownFailure(Texts.get(R.string.ext_back_no_bundle));
        });
    }

    /** 다시 깔지 못한다. 가져온 우분투에 멀쩡히 있는 것은 고장이 아니라 그대로 쓰고, 허용받기 전이면 알릴 것도 없다 */
    private void bad(String id, String why) throws IOException {
        boolean here = here(id);
        ready.remove(id);
        ext.phone.settled(List.of(id), !here);
        if (here && !allowed) {
            Log.i(Extensions.TAG, id + " 은(는) 다시 깔 수 없지만 멀쩡해 그대로 씀: " + why);
            return;
        }
        bad.add(id);
        lines.add(id + ": " + why);
    }

    /** 게스트에 제대로 있다. 깔다가 실패하면 바뀌므로 지금의 기록을 본다 */
    private boolean here(String id) {
        Records.Entry e = Records.read(ext.port.guestHome()).get(id);
        return e != null && e.installed() && ext.placed(e);
    }

    /** 꼭 있어야 하는데 없는 의존의 id. 없으면 null */
    private String missing(Extensions.Ready r) {
        for (Depend d : Depend.of(r.candidate().manifest())) if (!d.optional() && !ready.containsKey(d.id()) && !here(d.id())) return d.id();
        return null;
    }

    /** 깔 차례로, 엔진도 된다고 한 것만. 안 되는 것은 {@link #bad} 로 뺀다. 엔진이 답 없이 꺼졌으면 null */
    private List<Extensions.Ready> checked() throws IOException, InterruptedException {
        ext.port.writeOwnedFiles();
        while (true) {
            List<Extensions.Ready> order = order();
            if (order.isEmpty()) return order;
            List<String> args = new ArrayList<>(List.of("check"));
            for (Extensions.Ready r : order) {
                args.add(r.bundle().dir.getPath());
                if (records.containsKey(r.candidate().id())) args.add("--again");
            }
            GuestEngine.Answer a = ext.engine(args.toArray(new String[0]));
            ext.checkCancelled();
            if (a.end() == GuestEngine.End.DONE) return order;
            String ext = a.error() == null ? "" : a.error().optString("ext");
            if (!ready.containsKey(ext)) {
                if (a.end() == GuestEngine.End.LOST || a.end() == GuestEngine.End.BUSY) return null;
                throw new ShownFailure(EngineText.reason(a.error()));
            }
            bad(ext, EngineText.reason(a.error()));
        }
    }

    private List<Extensions.Ready> order() throws IOException {
        List<Extensions.Ready> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String id : List.copyOf(ready.keySet())) visit(id, seen, out);
        return out;
    }

    /** 의존이 먼저 (권하는 것도). 기다리는 것에 기대면 함께 기다린다 */
    private void visit(String id, Set<String> seen, List<Extensions.Ready> out) throws IOException {
        Extensions.Ready r = ready.get(id);
        if (r == null || !seen.add(id)) return;
        List<Depend> depends = Depend.of(r.candidate().manifest());
        for (Depend d : depends) visit(d.id(), seen, out);
        if (depends.stream().anyMatch(d -> !d.optional() && waiting.contains(d.id()))) {
            waiting.add(id);
            ready.remove(id);
            return;
        }
        String missing = missing(r);
        if (missing != null) bad(id, Texts.get(R.string.ext_back_needs, missing));
        else out.add(r);
    }
}
