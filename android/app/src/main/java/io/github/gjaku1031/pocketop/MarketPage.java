package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.extension.ExtensionSettings;
import io.github.gjaku1031.pocketop.extension.Extensions;
import io.github.gjaku1031.pocketop.extension.Market;
import io.github.gjaku1031.pocketop.extension.MarketDesk;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

/**
 * 마켓 페이지의 뷰 (#38): 위에 칸, 왼쪽에 목록, 오른쪽에 고른 확장. 목록의 칸은 이름·상태·소개 한 줄뿐이고 제작자와 판과 긴 설명은 고른 뒤에 보인다 (#170).
 * 무엇을 보이고 무엇을 누를 수 있는지는 {@link Market} 이, 누른 뒤의 일은 {@link MarketDesk} 가 정한다.
 * 허용을 묻는 창은 여기에 없다: 폰 모달이 이 페이지 위에 뜬다 ({@link Extensions}).
 * 모양은 설정 화면의 것을 같이 쓴다 ({@link SettingsView}).
 */
final class MarketPage {
    /** 아이콘이 없거나 앱의 글꼴에 없는 확장: nf-md-puzzle */
    private static final String I_DEFAULT = "\udb81\udc31";
    private static final String ON = "● ", OFF = "○ ";

    final LinearLayout view;
    private final Context c;
    private final Typeface iconFace;
    private final MarketDesk desk;
    /** 개발자 옵션이 켜져 있다. 파일 창을 연다 */
    private final BooleanSupplier developer;
    private final Runnable pickFile;
    private final LinearLayout tabs, status, list, detail;
    private final ScrollView detailScroll;
    private final Paint glyphs = new Paint();
    private Market.Tab tab = Market.Tab.OFFICIAL;
    /** 고른 확장의 id. 없으면 null */
    private String picked;
    /** 함께 깔지 않기로 뺀, 권하는 의존 */
    private final Set<String> dropped = new HashSet<>();
    /** 지우기 전에 물은 것과 그 답 */
    private MarketDesk.Question asked;
    private boolean purge, keep;
    private MarketDesk.State shown = MarketDesk.State.NONE;
    private List<ExtensionSettings.Shown> settings = List.of();
    /** 고른 확장의 설정 항목 (#40) */
    private final SettingsView.Rows settingRows;

    MarketPage(Context c, Typeface iconFace, MarketDesk desk, SettingsView.Listener pressed, BooleanSupplier developer, Runnable pickFile) {
        this.c = c;
        this.iconFace = iconFace;
        this.desk = desk;
        this.developer = developer;
        this.pickFile = pickFile;
        glyphs.setTypeface(iconFace);
        settingRows = new SettingsView.Rows(c, iconFace, pressed);
        view = SettingsView.column(c);
        view.setPadding(dp(10), dp(3), dp(10), dp(8));
        tabs = new LinearLayout(c);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        view.addView(tabs, SettingsView.gap(c));
        status = new LinearLayout(c);
        status.setGravity(Gravity.CENTER_VERTICAL);
        view.addView(status, SettingsView.gap(c));
        list = SettingsView.column(c);
        detail = SettingsView.column(c);
        LinearLayout body = new LinearLayout(c);
        body.addView(scroll(list), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 4f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 6f);
        lp.setMarginStart(dp(12));
        detailScroll = scroll(detail);
        body.addView(detailScroll, lp);
        view.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private int dp(float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    private ScrollView scroll(View v) {
        ScrollView s = new ScrollView(c);
        s.setFocusable(false);   // 포커스를 가져가면 잡은 마우스가 풀린다
        s.addView(v);
        return s;
    }

    /** 페이지를 열었다 */
    void opened() {
        picked = null;
        dropped.clear();
        desk.opened();
        show(desk.state(), settings);   // 받는 중에 다시 열면 상태가 그대로라 아무도 그리지 않는다: 앞에 고른 확장이 남아 보인다
    }

    /** 새로 세운 폰 화면의 페이지가 앞의 페이지에서 보던 것을 잇는다 (#43). 그리기는 바로 뒤의 {@link #show} 가 한다 */
    void succeed(MarketPage old) {
        tab = old.tab;
        picked = old.picked;
        dropped.addAll(old.dropped);
        asked = old.asked;
        purge = old.purge;
        keep = old.keep;
    }

    /** 연 다음에: 개발자 옵션에서 넣은 주소의 저장소를 커뮤니티 칸에 더하고 그 칸을 보인다 (결정 92). 다른 일을 하는 중이라 못 하면 false */
    boolean add(Repository from) {
        tab = Market.Tab.COMMUNITY;
        boolean begun = desk.add(from);
        show(desk.state(), settings);
        return begun;
    }

    /** 연 다음에: 파일 창에서 고른 꾸러미를 깐다 (이 저장소 #171). 끝나면 보일 칸으로 간다. 다른 일을 하는 중이라 못 하면 false */
    boolean install(MarketDesk.Picked file) {
        tab = Market.Tab.INSTALLED;
        picked = null;
        boolean begun = desk.installFile(file);
        show(desk.state(), settings);
        return begun;
    }

    /** 이것으로 그린다 */
    void show(MarketDesk.State s, List<ExtensionSettings.Shown> all) {
        boolean same = s.equals(shown);
        shown = s;
        settings = all;
        List<SettingsPage.Row> rows = picked == null ? List.of() : SettingsExtensions.of(picked, all);
        if (same && !rows.isEmpty() && settingRows.view.getParent() != null) {   // 설정값만 바뀌었다: ＋ 를 잇달아 누르는 사이에 화면을 갈아 끼우지 않는다
            settingRows.show(rows);
            return;
        }
        if (s.question() != asked) {
            asked = s.question();
            purge = keep = false;
            if (asked != null) detailScroll.scrollTo(0, 0);
        }
        draw();
    }

    private void draw() {
        drawTabs();
        drawStatus();
        drawList();
        drawDetail();
    }

    // ================= 위 =================
    private void drawTabs() {
        tabs.removeAllViews();
        for (Market.Tab t : Market.Tab.values()) {
            TextView b = button(MarketWords.tab(t), t == tab ? TileGrid.ON : TileGrid.TEXT, t == tab ? TileGrid.PRESSED : TileGrid.TILE, () -> go(t));
            tabs.addView(b, side(tabs.getChildCount() > 0));
        }
        tabs.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        int updates = shown.market() == null ? 0 : shown.market().updates().size();
        if (updates > 0) tabs.addView(act(Texts.get(R.string.market_update_all, updates), TileGrid.ACCENT, () -> desk.updateAll(shown.market())), side(true));
    }

    private void go(Market.Tab t) {
        if (t == tab) return;
        tab = t;
        pick(null);
    }

    private void pick(String id) {
        picked = id;
        dropped.clear();
        detailScroll.scrollTo(0, 0);
        draw();
        desk.dismiss();   // 묻던 것과 지난 결과는 앞에 고른 것의 이야기다
    }

    /** 상세에서 다른 확장으로 간다: 설치됨 칸에는 없을 수 있어 늘 공식 칸에서 연다 */
    private void open(Market.Item i) {
        tab = Market.Tab.OFFICIAL;
        pick(i.id);
    }

    /** 하는 일, 아니면 목록을 못 받은 까닭. 보일 것이 없으면 줄도 없다 */
    private void drawStatus() {
        status.removeAllViews();
        MarketDesk.Job job = shown.job();
        java.io.IOException problem = shown.market() == null ? null : shown.market().problem();
        String text = job != null ? MarketWords.job(job) : shown.busy() ? Texts.get(R.string.market_busy)
                : shown.refreshing() ? Texts.get(R.string.market_refreshing) : problem != null ? FailureText.text(problem) : null;
        status.setVisibility(text == null ? View.GONE : View.VISIBLE);
        if (text == null) return;
        status.addView(text(text, 14, job != null ? TileGrid.ACCENT : TileGrid.SUB, job != null), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        // 제거는 그만둘 수 없다 (규격 5.3)
        if (job != null && job.act() != Market.Act.REMOVE) status.addView(button(Texts.get(R.string.market_cancel), TileGrid.TEXT, TileGrid.TILE, desk::cancel), side(true));
    }

    // ================= 목록 =================
    private void drawList() {
        list.removeAllViews();
        if (shown.market() == null) return;
        if (tab == Market.Tab.COMMUNITY) list.addView(text(Texts.get(R.string.market_community_note), 13, TileGrid.SUB, false), SettingsView.gap(c));
        if (tab == Market.Tab.INSTALLED && developer.getAsBoolean()) {
            list.addView(button(Texts.get(R.string.market_file), TileGrid.ACCENT, TileGrid.TILE, pickFile), SettingsView.gap(c));
            list.addView(text(Texts.get(R.string.market_file_note), 13, TileGrid.SUB, false), SettingsView.gap(c));
        }
        List<Market.Item> items = shown.market().rows(tab);
        if (items.isEmpty()) list.addView(text(MarketWords.empty(tab), 15, TileGrid.SUB, false), SettingsView.gap(c));
        for (Market.Item i : items) list.addView(row(i, () -> pick(i.id)), SettingsView.gap(c));
    }

    /** 이름과 그 뒤의 상태. 나란히 놓을 너비가 없으면 (큰 글자, 긴 이름) 상태를 아랫줄로 내린다: 어느 쪽도 자르지 않는다 */
    private static final class NameLine extends LinearLayout {
        NameLine(Context c) { super(c); }

        /** @param gap 앞의 것과의 사이. 아랫줄로 내려가면 쓰지 않는다 */
        void add(TextView mark, int gap) {
            getChildAt(getChildCount() - 1).setPadding(0, 0, gap, 0);
            addView(mark);
        }

        @Override protected void onMeasure(int width, int height) {
            int want = 0, any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(any, any);
                want += getChildAt(i).getMeasuredWidth();
            }
            boolean fits = MeasureSpec.getMode(width) == MeasureSpec.UNSPECIFIED || want <= MeasureSpec.getSize(width);
            setOrientation(fits ? HORIZONTAL : VERTICAL);
            super.onMeasure(width, height);
        }
    }

    private View row(Market.Item i, Runnable pressed) {
        boolean grey = i.acts.isEmpty() && i.installed == null;   // 깔 수 없다: 회색에 까닭 한 줄 (규격 3.2)
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = text(i.icon != null && glyphs.hasGlyph(i.icon) ? i.icon : I_DEFAULT, 24, grey ? TileGrid.SUB : TileGrid.ACCENT, false);
        icon.setTypeface(iconFace);
        icon.setPadding(0, 0, dp(12), 0);
        row.addView(icon);
        LinearLayout texts = SettingsView.column(c);
        NameLine name = new NameLine(c);
        name.addView(text(i.name, 16, grey ? TileGrid.SUB : TileGrid.TEXT, true));
        if (!i.official) name.add(text(Texts.get(i.made ? R.string.market_mark_made : R.string.market_mark_unchecked), 13, i.made ? TileGrid.ACCENT : TileGrid.BAD, true), dp(8));
        String mark = MarketWords.mark(i.mark);
        if (mark != null) name.add(text(mark, 13, color(i.mark), true), dp(8));
        texts.addView(name);
        String about = grey && i.why != null ? i.why : i.summary;
        if (!about.isEmpty()) {
            TextView line = text(about, 13, grey ? TileGrid.WARN : TileGrid.SUB, false);
            line.setSingleLine();
            line.setEllipsize(TextUtils.TruncateAt.END);   // 나머지는 누르면 상세에 있다
            texts.addView(line);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        SettingsView.press(c, row, i.id.equals(picked) ? TileGrid.PRESSED : TileGrid.TILE, pressed);
        return row;
    }

    private static int color(Market.Mark m) {
        return switch (m) {
            case GONE, BROKEN -> TileGrid.BAD;
            case RESTING -> TileGrid.SUB;
            case UPDATE -> TileGrid.ACCENT;
            default -> TileGrid.ON;
        };
    }

    // ================= 고른 확장 =================
    private void drawDetail() {
        detail.removeAllViews();
        for (Extensions.Result r : shown.results()) {
            add(r.title(), 16, r.done() ? TileGrid.ON : TileGrid.WARN, true);
            for (String l : r.lines()) add(l, 13, TileGrid.SUB, false);
        }
        if (shown.question() != null) {
            drawQuestion(shown.question());
            return;
        }
        Market.Item i = shown.market() == null || picked == null ? null : shown.market().find(tab, picked);
        if (i != null) drawItem(shown.market().detail(i));
        else if (shown.results().isEmpty()) add(Texts.get(R.string.market_pick), 15, TileGrid.SUB, false);
    }

    private void drawItem(Market.Detail d) {
        Market.Item i = d.item();
        add(i.name, 20, TileGrid.TEXT, true);
        if (!i.summary.isEmpty()) add(i.summary, 15, TileGrid.TEXT, false);
        if (d.whole() != null) detail.addView(button(Texts.get(R.string.market_part_of, d.whole().name), TileGrid.ACCENT, TileGrid.TILE, () -> open(d.whole())), SettingsView.gap(c));
        if (d.warning() != null) add(d.warning(), 14, TileGrid.BAD, true);
        if (i.why != null && i.mark != Market.Mark.GONE) add(i.why, 14, TileGrid.WARN, true);
        if (!d.choices().isEmpty()) {
            add(Texts.get(R.string.market_optional), 14, TileGrid.SUB, true);
            for (Market.Choice o : d.choices()) toggle(o.name(), !dropped.contains(o.id()), () -> { if (!dropped.remove(o.id())) dropped.add(o.id()); });
        }
        LinearLayout acts = new LinearLayout(c);
        for (Market.Act a : i.acts) acts.addView(act(MarketWords.act(a), a == Market.Act.REMOVE ? TileGrid.BAD : TileGrid.ON, () -> press(a, d)), side(acts.getChildCount() > 0));
        detail.addView(acts, SettingsView.gap(c));
        if (!d.description().isEmpty()) add(d.description(), 14, TileGrid.TEXT, false);
        if (!d.parts().isEmpty()) {
            add(Texts.get(R.string.market_parts), 14, TileGrid.SUB, true);
            for (Market.Item p : d.parts()) detail.addView(row(p, () -> open(p)), SettingsView.gap(c));
        }
        for (Market.Detail p : d.components()) {
            add(Texts.get(R.string.market_component, p.item().name), 14, TileGrid.TEXT, true);
            String mark = MarketWords.mark(p.item().mark);
            add(p.item().version() + (mark == null ? "" : " · " + mark), 13, mark == null ? TileGrid.SUB : color(p.item().mark), false);
            if (p.item().why != null) add(p.item().why, 13, TileGrid.WARN, false);
            if (!p.description().isEmpty()) add(p.description(), 13, TileGrid.SUB, false);
        }
        List<SettingsPage.Row> rows = i.installed == null ? List.of() : SettingsExtensions.of(i.id, settings);
        if (!rows.isEmpty()) {
            add(Texts.get(R.string.home_settings), 14, TileGrid.SUB, true);
            settingRows.show(rows);
            detail.addView(settingRows.view);
        }
        for (String f : d.facts()) add(f, 13, TileGrid.SUB, false);
        declared(null, d.groups());
        for (Market.Detail p : d.components()) declared(p.item().name, p.groups());
    }

    /** @param of 부품이면 그 이름: 어느 줄이 누구 것인지 가른다. 고른 확장이면 null */
    private void declared(String of, List<PocketopRequest.Group> groups) {
        if (groups.isEmpty()) return;
        if (of != null) add(Texts.get(R.string.market_component, of), 14, TileGrid.TEXT, true);
        add(Texts.get(R.string.market_declared), 13, TileGrid.SUB, false);
        for (PocketopRequest.Group g : groups) {
            add(g.title(), 14, g.loud() ? TileGrid.BAD : TileGrid.TEXT, true);
            for (String l : g.lines()) add(l, 13, TileGrid.SUB, false);
        }
    }

    private void press(Market.Act a, Market.Detail d) {
        Set<String> with = d.choices().stream().map(Market.Choice::id).filter(id -> !dropped.contains(id)).collect(Collectors.toSet());
        switch (a) {
            case INSTALL, UPDATE, AGAIN -> desk.install(d.item(), with);
            case SWAP -> desk.askSwap(shown.market(), d.item(), with);
            case REMOVE -> desk.askRemoval(shown.market(), d.item());
        }
    }

    private void drawQuestion(MarketDesk.Question q) {
        add(q.title(), 18, TileGrid.TEXT, true);
        for (String l : q.lines()) add(l, 14, TileGrid.SUB, false);
        if (q.data()) toggle(Texts.get(R.string.market_remove_purge), purge, () -> purge = !purge);
        if (q.changed()) toggle(Texts.get(R.string.market_remove_keep), keep, () -> keep = !keep);
        LinearLayout acts = new LinearLayout(c);
        acts.addView(act(Texts.get(q.then() == null ? R.string.market_remove : R.string.market_swap), TileGrid.BAD, () -> desk.remove(q, purge, keep)), side(false));
        acts.addView(button(Texts.get(R.string.market_cancel), TileGrid.TEXT, TileGrid.TILE, desk::dismiss), side(true));
        detail.addView(acts, SettingsView.gap(c));
    }

    // ================= 모양 =================
    private TextView text(String s, float sp, int color, boolean bold) { return SettingsView.text(c, s, sp, color, bold); }

    private void add(String s, float sp, int color, boolean bold) { detail.addView(text(s, sp, color, bold), SettingsView.gap(c)); }

    private TextView button(String s, int fg, int bg, Runnable r) {
        TextView t = text(s, 16, fg, true);
        t.setGravity(Gravity.CENTER);
        SettingsView.press(c, t, bg, r);
        return t;
    }

    /** 확장을 바꾸는 단추: 다른 확장 일이 도는 동안에는 흐리고 눌리지 않는다 */
    private TextView act(String s, int fg, Runnable r) {
        TextView t = button(s, fg, TileGrid.PRESSED, r);
        t.setEnabled(!shown.busy());
        if (shown.busy()) t.setAlpha(0.4f);
        return t;
    }

    private void toggle(String name, boolean on, Runnable flip) {
        TextView t = text((on ? ON : OFF) + name, 15, on ? TileGrid.ON : TileGrid.TEXT, true);
        t.setGravity(Gravity.CENTER_VERTICAL);
        SettingsView.press(c, t, TileGrid.TILE, () -> { flip.run(); drawDetail(); });
        detail.addView(t, SettingsView.gap(c));
    }

    private LinearLayout.LayoutParams side(boolean apart) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (apart) lp.setMarginStart(dp(6));
        return lp;
    }

    /** 지금 보이는 것 (디버그 {@code gui "page market"}) */
    @NotShown("디버그 인텐트의 답")
    String describe() {
        String items = shown.market() == null ? "(아직)" : shown.market().rows(tab).stream().map(i -> i.id + "|" + i.mark + "|" + i.acts + (i.why == null ? "" : "|" + i.why)).collect(Collectors.joining(" "));
        return tab + " " + items + " 고른 것=" + picked + " 일=" + shown.job() + " 물음=" + (asked == null ? null : asked.title() + asked.lines()) + " 결과=" + shown.results() + " 설정=" + (picked == null ? List.of() : SettingsExtensions.of(picked, settings));
    }
}
