package io.github.gjaku1031.pocketop.notice;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 지난 알림. 제목·결과·시각과 누르면 여는 자리만 담는다: 본문·입력한 값·코드는 여기까지 오지 않는다.
 * 잠그지 않는다 ({@link Notices} 가 제 잠금 안에서만 부른다).
 */
final class PastNotices {
    static final int MAX = 50;

    /** 저장하는 곳. 운영은 앱 파일 하나 */
    interface Store {
        /** 저장한 글. 없거나 읽지 못하면 null */
        String load();
        void save(String text);
    }

    private static final class Row {
        final long id, at;
        final String title;
        final Notices.Opens opens;
        Outcome outcome;
        boolean unread;

        Row(long id, long at, String title, Outcome outcome, boolean unread, Notices.Opens opens) {
            this.id = id; this.at = at; this.title = title; this.outcome = outcome; this.unread = unread; this.opens = opens;
        }
    }

    private final Store store;
    /** 새 것이 앞 */
    private final List<Row> rows = new ArrayList<>();

    PastNotices(Store store) {
        this.store = store;
        load();
    }

    private void load() {
        String text = store.load();
        if (text == null) return;
        boolean lost = false;
        try {
            JSONArray a = new JSONArray(text);
            for (int i = 0; i < a.length() && i < MAX; i++) {
                JSONObject o = a.getJSONObject(i);
                Outcome out = Outcome.valueOf(o.getString("outcome"));
                boolean unread = o.optBoolean("unread");
                // 지난 프로세스가 답을 기다리다 꺼졌다: 묻던 명령도 같이 사라졌으니 거절이다
                if (out == Outcome.WAITING) { out = Outcome.LOST; unread = true; lost = true; }
                rows.add(new Row(-1, o.getLong("at"), o.getString("title"), out, unread, o.has("opens") ? Notices.Opens.valueOf(o.getString("opens")) : null));
            }
        } catch (JSONException | IllegalArgumentException e) {
            rows.clear();   // 깨졌거나 모르는 판의 파일: 목록은 잃어도 되는 것이라 새로 시작한다
        }
        if (lost) save();
    }

    /** id 는 이 프로세스의 요청 번호 ({@link #set} 이 찾는다) */
    void add(long id, long at, String title, Outcome outcome) { add(id, at, title, outcome, null); }

    private void add(long id, long at, String title, Outcome outcome, Notices.Opens opens) {
        rows.add(0, new Row(id, at, title, outcome, outcome.unseen, opens));
        while (rows.size() > MAX) rows.remove(rows.size() - 1);
        save();
    }

    void tell(long id, long at, String title, Notices.Opens opens) {
        rows.removeIf(r -> r.outcome == Outcome.TOLD && r.title.equals(title));
        add(id, at, title, Outcome.TOLD, opens);
    }

    /** 바뀐 것이 있으면 true */
    boolean untell(Notices.Opens opens) {
        if (!rows.removeIf(r -> r.opens == opens)) return false;
        save();
        return true;
    }

    /** 그 요청의 결과. 목록에 없으면 (처음부터 적지 않았거나 밀려났으면) 새로 적는다 */
    void set(long id, long at, String title, Outcome outcome) {
        for (Row r : rows) {
            if (r.id != id) continue;
            r.outcome = outcome;
            r.unread = outcome.unseen;
            save();
            return;
        }
        add(id, at, title, outcome);
    }

    /** 그 요청의 결과. 목록에 없으면 null */
    Outcome outcome(long id) {
        for (Row r : rows) if (r.id == id) return r.outcome;
        return null;
    }

    int unread() {
        int n = 0;
        for (Row r : rows) if (r.unread) n++;
        return n;
    }

    /** 바뀐 것이 있으면 true */
    boolean read() {
        if (unread() == 0) return false;
        for (Row r : rows) r.unread = false;
        save();
        return true;
    }

    /** 끝난 것을 모두 지운다. 기다리는 요청의 줄은 남긴다: 끝나면 그 결과가 거기 적히고, 앱이 꺼지면 거절로 남아야 한다 */
    boolean clear() {
        if (!rows.removeIf(r -> r.outcome != Outcome.WAITING)) return false;
        save();
        return true;
    }

    /** 끝난 것 하나를 지운다. 번호는 저장하지 않아 보이는 값으로 찾는다: 값이 같은 줄은 어느 것을 지워도 같다 */
    boolean remove(Notices.Past p) {
        for (Row r : rows) {
            if (r.outcome == Outcome.WAITING || !past(r).equals(p)) continue;
            rows.remove(r);
            save();
            return true;
        }
        return false;
    }

    private static Notices.Past past(Row r) { return new Notices.Past(r.at, r.title, r.outcome, r.opens); }

    /** 끝난 것만 (기다리는 것은 모달이 보인다) */
    List<Notices.Past> list() {
        List<Notices.Past> out = new ArrayList<>();
        for (Row r : rows) if (r.outcome != Outcome.WAITING) out.add(past(r));
        return out;
    }

    private void save() {
        JSONArray a = new JSONArray();
        try {
            for (Row r : rows)
                a.put(new JSONObject().put("at", r.at).put("title", r.title).put("outcome", r.outcome.name()).put("unread", r.unread)
                        .putOpt("opens", r.opens == null ? null : r.opens.name()));
        } catch (JSONException e) { throw new IllegalStateException(e); }
        store.save(a.toString());
    }
}
