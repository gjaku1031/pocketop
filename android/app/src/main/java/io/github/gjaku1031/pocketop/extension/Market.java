package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.ExtVersion;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 마켓이 보일 것 (#38, ADR-0053): 받은 목록과 깔린 확장의 기록을 견준 한 장. 바뀌지 않는다.
 * <p>
 * 깔 수 있는지를 여기서 보는 것은 보이기 위해서다. 깔 때는 {@link Extensions} 가 받은 묶음으로 처음부터 다시 본다: 여기의 manifest 는 목록이 베껴 온 것이다.
 * 제작자가 쓴 글은 모두 {@link UntrustedText} 를 지나서 나간다. 안드로이드 화면을 쓰지 않는다 (단위 시험).
 */
public final class Market {
    public enum Tab { OFFICIAL, COMMUNITY, INSTALLED }

    /** 깔린 확장의 상태 (규격 5.5) */
    public enum Mark {
        /** 깔려 있지 않다 */
        NONE,
        INSTALLED,
        /** 목록에 더 높은 판이 있고 이 폰에 깔 수 있다 */
        UPDATE,
        /** 조건이 사라져 쉰다 */
        RESTING,
        BROKEN,
        /** 목록에서 내려갔다 (결정 34) */
        GONE
    }

    /** 할 수 있는 일 */
    public enum Act {
        INSTALL,
        /** 함께 쓸 수 없는 깔린 확장을 지우고 깐다 (규격 3.4) */
        SWAP,
        UPDATE,
        /** 고장난 것을 깔려 있는 그 묶음으로 다시 (규격 5.5). 태그 없는 저장소의 것이면 새 끝 커밋으로 (규격 2장) */
        AGAIN,
        REMOVE
    }

    /** 확장 하나 */
    public static final class Item {
        public final String id, name;
        /** 목록의 한 줄과 제작자. 읽지 못했으면 "" */
        public final String summary, author;
        /** 공식 목록의 것이거나 거기서 깔았다 */
        public final boolean official;
        /** 앱의 아이콘 글꼴의 글자. 없거나 그림 파일이면 null: 그림은 묶음 안에 있어 깔기 전에는 없다 */
        public final String icon;
        /** 깔려 있는 판. 깔려 있지 않으면 null */
        public final String installed;
        public final Mark mark;
        /** 깔거나 올릴 수 없거나, 쉬거나, 고장이거나, 내려간 까닭. 없으면 null */
        public final String why;
        public final List<Act> acts;
        /** 설치 가이드가 권하는 꼴. 권하지 않으면 null. 고른 채로 보일지만 정하고, 깔 때 묻는 것은 다른 확장과 같다 */
        public final ExtensionEntry.Recommended recommended;
        /** 깔거나 올리거나 다시 깔 목록의 항목. 없으면 null */
        final ExtensionEntry entry;
        /** 상세에 보일 판의 manifest: 깔거나 올릴 것, 아니면 깔려 있는 것. 읽지 못했으면 null */
        final Manifest manifest;
        /** 깔려 있는 것 가운데 함께 쓸 수 없는 것 */
        final List<String> conflicts;
        /** 다시 깔 것이 목록이 아니라 폰에 남긴 묶음이다 ({@link Extensions#reinstall}) */
        final boolean kept;
        /** 앱에 실려 나오는 확장이면 그 기능: 깔기와 지우기가 앱의 스위치다 (ADR-0054). 아니면 null */
        public final AppFeatures.Feature feature;
        /** 우분투의 Claude 가 만들었다 (ADR-0064): 고치는 것도 Claude 에게 말해서 한다 */
        public final boolean made;
        /** 깔린 것의 출처 ({@link Origin#text}). 폰이 모르면 빈 글 ({@link #origin}), 깔려 있지 않으면 null */
        final String origin;
        /** 함께 올릴, 이것이 쓰는 부품 (#189). 부품에는 줄이 없어 이 줄의 업데이트가 부품의 업데이트다 */
        final List<ExtensionEntry> along;

        /** i 의 업데이트가 부품도 올린다 */
        private Item(Item i, List<ExtensionEntry> along) {
            id = i.id;
            name = i.name;
            summary = i.summary;
            author = i.author;
            official = i.official;
            icon = i.icon;
            installed = i.installed;
            mark = i.mark == Mark.INSTALLED ? Mark.UPDATE : i.mark;
            why = i.why;
            acts = i.acts.contains(Act.UPDATE) ? i.acts : Stream.concat(Stream.of(Act.UPDATE), i.acts.stream()).collect(Collectors.toList());
            recommended = i.recommended;
            entry = i.entry;
            manifest = i.manifest;
            conflicts = i.conflicts;
            kept = i.kept;
            feature = i.feature;
            made = i.made;
            origin = i.origin;
            this.along = along;
        }

        /** 이 확장 자신이 올라간다. 아니면 '업데이트' 는 부품의 것뿐이다 */
        boolean rises() { return acts.contains(Act.UPDATE) && manifest != null && !manifest.version().equals(installed); }

        /** 깔린 것이나, 깔려 있다가 우분투와 함께 없어진 것 */
        private Item(String id, Read shown, String origin, String installed, Mark mark, String why, List<Act> acts, ExtensionEntry entry, boolean kept) {
            this(id, shown, origin.equals(Origin.OFFICIAL_TEXT), origin, installed, mark, why, acts, entry, List.of(), kept);
        }

        private Item(String id, Read shown, boolean official, String origin, String installed, Mark mark, String why, List<Act> acts, ExtensionEntry entry, List<String> conflicts, boolean kept) {
            this.id = id;
            this.manifest = shown.manifest;
            this.name = shown.name;
            this.summary = manifest == null ? "" : UntrustedText.name(local(manifest.json().get("summary")), "");
            this.author = manifest == null ? "" : UntrustedText.name((String) Manifest.map(manifest.json().get("author")).get("name"), "");
            this.icon = manifest != null && manifest.json().get("icon") instanceof String s && s.startsWith("nf:") ? Character.toString(Integer.parseInt(s.substring(3), 16)) : null;
            this.official = official;
            this.origin = origin;
            this.made = Origin.MADE.text().equals(origin);
            this.installed = installed;
            this.mark = mark;
            this.why = why;
            this.acts = List.copyOf(acts);
            this.entry = entry;
            this.recommended = entry == null ? null : entry.recommended;
            this.conflicts = List.copyOf(conflicts);
            this.kept = kept;
            this.feature = null;
            this.along = List.of();
        }

        /**
         * 앱에 실려 나오는 확장.
         *
         * @param installed 깔려 있으면 앱의 판 (앱과 함께 나온다), 아니면 null
         * @param users     이 기능을 쓰는 깔린 확장의 이름. 있으면 지울 수 없다
         */
        private Item(AppFeatures.Feature f, String installed, List<String> users) {
            id = f.id;
            name = f.title();
            summary = f.summary();
            author = "Pocketop";
            icon = f.icon;
            official = true;
            this.installed = installed;
            mark = installed == null ? Mark.NONE : Mark.INSTALLED;
            boolean held = installed != null && !users.isEmpty();
            why = held ? Texts.get(R.string.market_feature_used, String.join(", ", users)) : null;
            acts = held ? List.of() : List.of(installed == null ? Act.INSTALL : Act.REMOVE);
            recommended = ExtensionEntry.Recommended.CHECKED;   // 받을 것이 없고, 결정 51·93 이 고른 채로 권한다
            entry = null;
            manifest = null;
            conflicts = List.of();
            kept = false;
            feature = f;
            origin = null;
            along = List.of();
            made = false;
        }

        /** 상세에 보일 판: 깔거나 올리면 될 판이고, 깔린 것뿐이면 그 판 */
        public String version() { return manifest != null ? manifest.version() : entry != null ? entry.version.toString() : installed; }
    }

    /** 함께 깔기를 권하는 확장 하나 (규격 3.4 optional) */
    public record Choice(String id, String name) { }

    /**
     * 확장 하나의 상세.
     *
     * @param warning 빨갛게 보일 것: 확인 안 됨, 내려간 까닭. 없으면 null
     * @param facts   제작자, 판, 필요한 것, 의존 같은 한 줄들
     * @param groups  제작자가 밝힌 권한과 명령. 확인창의 줄과 같은 것이다 ({@link Consent})
     * @param whole   이것을 품는 확장 (공식 칸의 것). 없으면 null
     * @param parts   이것에 들어 있는 확장 (공식 칸의 것). 칸의 줄로는 보이지 않는다 ({@link #rows})
     * @param components 이것이 쓰는 부품의 상세 (#189). 제 줄이 없어 판과 설명과 권한을 여기에 보인다
     * @param choices 깔 때 고른 채로 보일, 권하는 의존. 이미 깔린 것, 목록에 없는 것, 이 폰에 안 맞거나 깔린 것과 충돌하는 것은 빠진다: 고른 채로 두면 그것 때문에 이 확장까지 거절된다
     */
    public record Detail(Item item, String warning, List<String> facts, String description, List<PocketopRequest.Group> groups, List<Choice> choices, Item whole, List<Item> parts, List<Detail> components) { }

    /** manifest 하나를 읽은 것. why 는 이 폰에 안 맞는 까닭이고 맞으면 null */
    private record Read(Manifest manifest, String name, String why) { }

    /** 이것으로 견주었다. 깔 때도 이것에서 찾는다: 보고 고른 것과 깔리는 것이 같은 목록의 것이 되게 */
    final Catalog.View view;
    private final ManifestReader reader;
    private final Extensions.Port port;
    private final Fit.Device device;
    private final boolean busy;
    /** 깔린 것. 폰이 출처를 알면 게스트의 기록이 아니라 그것을 든다 */
    private final Map<String, Records.Entry> records;
    /** 게스트의 기록은 공식이라는데 폰이 모르는 것 */
    private final Set<String> unsure = new HashSet<>();
    /** 우분투가 바뀐 뒤 다시 깔지 않았거나 못 깐 것 (규격 5.4). 게스트에 기록이 없는 것도 든다 */
    private final Map<String, PhoneRecords.Entry> lost = new TreeMap<>();
    /** 깔린 확장의 manifest */
    private final Map<String, Read> placed = new HashMap<>();
    private final Map<Tab, List<Item>> items;
    /** 다른 확장에 들어 있는 공식 확장 → 그것을 품는 확장 (#181) */
    private final Map<String, String> wholes = new HashMap<>();
    /** 공식 목록이 부품이라고 적은 것 (#189) */
    private final Set<String> components = new HashSet<>();
    /** 그 칸에 줄로 보이지 않을 부품 */
    private final Map<Tab, Set<String>> hidden = new HashMap<>();

    /**
     * 파일과 기기를 읽으므로 뒷 스레드에서.
     *
     * @param lost 폰의 장부에서 '고장' 인 것
     * @param busy 확장 일이 돌고 있다: 그동안 하다 만 기록은 고장이 아니다
     */
    Market(Catalog.View view, Extensions.Port port, List<PhoneRecords.Entry> lost, boolean busy) throws IOException {
        this.view = view;
        this.port = port;
        this.busy = busy;
        reader = new ManifestReader(port.schema());
        device = port.device();
        PhoneRecords phone = new PhoneRecords(port.phone());
        Map<String, PhoneRecords.Entry> ledger = phone.read();
        records = phone.with(Records.read(port.guestHome()));   // 우분투 없이 폰에 둔 것도 깔린 것이다
        records.replaceAll((id, r) -> {
            String known = phone.known(ledger.get(id), id, r.digest());
            if (known != null) return r.from(known);
            if (r.origin().equals(Origin.OFFICIAL_TEXT)) unsure.add(id);
            return r;
        });
        for (PhoneRecords.Entry e : lost) this.lost.put(e.id(), e);
        for (Records.Entry r : records.values()) placed.put(r.id(), placed(r));
        for (ExtensionEntry e : view.official()) if (e.component) components.add(e.id);
        for (ExtensionEntry e : view.official()) if (e.partOf != null && holds(e)) wholes.put(e.id, e.partOf);
        List<Item> carried = Stream.of(AppFeatures.Feature.values()).filter(AppFeatures.Feature::carried).map(f -> new Item(f, port.carried(f) ? device.appVersion() : null, users(f))).collect(Collectors.toList());
        // 앱에 실려 나오는 것이 공식 칸의 맨 앞이다. 공식 목록에 같은 id 가 있으면 숨긴다: 그것을 까는 길은 앱의 스위치 하나다
        Map<Tab, List<Item>> items = Map.of(Tab.OFFICIAL, Stream.concat(carried.stream(), listed(view.official()).stream().filter(i -> AppFeatures.Feature.carried(i.id) == null)).collect(Collectors.toList()),
                Tab.COMMUNITY, listed(view.community()),
                Tab.INSTALLED, Stream.of(carried.stream().filter(i -> i.installed != null), records.values().stream().map(r -> installed(r, entry(r.id(), r.origin()))),
                        this.lost.values().stream().filter(e -> !records.containsKey(e.id())).map(e -> gone(e, entry(e.id(), e.origin())))).flatMap(s -> s).collect(Collectors.toList()));
        Map<String, List<ExtensionEntry>> along = hide(items);
        this.items = items.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, t -> t.getValue().stream()
                .map(i -> i.installed != null && along.containsKey(i.id) ? new Item(i, along.get(i.id)) : i).collect(Collectors.toList())));
    }

    // ================= 부품 (#189) =================
    /** 확장 → 그것이 꼭 있어야 하는 것 */
    private static Map<String, Set<String>> needs(Stream<Map.Entry<String, List<Depend>>> all) {
        Map<String, Set<String>> out = new HashMap<>();
        all.forEach(e -> out.put(e.getKey(), e.getValue().stream().filter(d -> !d.optional()).map(Depend::id).collect(Collectors.toSet())));
        return out;
    }

    /** 부품 c 를 쓰는, 부품이 아닌 확장. 부품의 부품이면 그 위까지 따라간다 */
    private Set<String> users(String c, Map<String, Set<String>> needs) {
        Set<String> out = new HashSet<>(), seen = new HashSet<>(Set.of(c));
        List<String> left = new ArrayList<>(List.of(c));
        while (!left.isEmpty()) {
            String at = left.remove(0);
            needs.forEach((user, all) -> {
                if (!all.contains(at)) return;
                if (!components.contains(user)) out.add(user);
                else if (seen.add(user)) left.add(user);
            });
        }
        return out;
    }

    /**
     * 줄로 보이지 않을 부품을 정하고, 그 부품의 새 판을 쓰는 확장에 얹는다. 확장 → 함께 올릴 부품.
     * 숨기는 것은 쓰는 확장의 줄이 대신할 수 있을 때뿐이다: 쓰는 것이 없거나, 고장 났거나, 공식인지 모르는 부품은 '설치됨' 에 제 줄로 있다.
     */
    private Map<String, List<ExtensionEntry>> hide(Map<Tab, List<Item>> items) {
        Map<String, Set<String>> listed = needs(items.get(Tab.OFFICIAL).stream().filter(i -> i.manifest != null).map(i -> Map.entry(i.id, Depend.of(i.manifest)))),
                placed = needs(records.values().stream().map(r -> Map.entry(r.id(), r.depends())));
        hidden.put(Tab.OFFICIAL, components.stream().filter(c -> !users(c, listed).isEmpty()).collect(Collectors.toSet()));
        Map<String, Item> have = new HashMap<>();
        for (Item i : items.get(Tab.INSTALLED)) have.put(i.id, i);
        Set<String> gone = new HashSet<>();
        Map<String, List<ExtensionEntry>> along = new HashMap<>();
        for (String c : components) {
            Item part = have.get(c);
            if (part == null || !part.official) continue;
            List<Item> users = users(c, placed).stream().map(have::get).filter(java.util.Objects::nonNull).collect(Collectors.toList());
            boolean hides = switch (part.mark) {
                case INSTALLED -> !users.isEmpty();
                case RESTING -> users.stream().anyMatch(u -> u.mark == Mark.RESTING);   // 부품만 쉬면 까닭을 볼 곳이 있어야 한다
                case UPDATE -> {
                    if (users.isEmpty()) yield false;
                    if (!taken(part, have)) yield true;   // 누르면 거절될 업데이트다
                    List<Item> carry = users.stream().filter(u -> u.mark == Mark.INSTALLED || u.mark == Mark.UPDATE).collect(Collectors.toList());
                    for (Item u : carry) along.computeIfAbsent(u.id, k -> new ArrayList<>()).add(part.entry);
                    yield !carry.isEmpty();
                }
                default -> false;
            };
            if (hides) gone.add(c);
        }
        hidden.put(Tab.INSTALLED, gone);
        return along;
    }

    /** 부품의 새 판이 그것에 기대는 깔린 확장 모두의 범위에 드나. 함께 올라갈 확장은 새 판의 범위로 본다 */
    private boolean taken(Item part, Map<String, Item> have) {
        for (Records.Entry r : records.values()) {
            Item i = have.get(r.id());
            List<Depend> needs = i != null && i.rises() ? Depend.of(i.manifest) : r.depends();
            for (Depend d : needs) if (!d.optional() && d.id().equals(part.id) && !Versions.satisfies(part.entry.version.toString(), d.range())) return false;
        }
        return true;
    }

    /** 이것이 쓰는 부품. 부품의 부품도 든다 */
    private List<Detail> components(Item i) {
        List<Detail> out = new ArrayList<>();
        if (i.manifest != null && !components.contains(i.id)) components(i.manifest, new HashSet<>(), out);
        return out;
    }

    private void components(Manifest m, Set<String> seen, List<Detail> out) {
        for (Depend d : Depend.of(m)) {
            Item c = d.optional() || !components.contains(d.id()) || !seen.add(d.id()) ? null : find(Tab.OFFICIAL, d.id());
            if (c == null) continue;
            out.add(detail(c));
            if (c.manifest != null) components(c.manifest, seen, out);
        }
    }

    /** 부품인가. 목록을 글로 보일 때 쓴다 */
    boolean component(Item i) { return i.entry != null && i.entry.component; }

    /** 그 칸의 확장 모두. 차례는 목록의 차례다 */
    public List<Item> items(Tab tab) { return items.get(tab); }

    /**
     * 그 칸에 줄로 보일 것. 부품은 쓰는 확장의 상세에 있다 ({@link Detail#components}).
     * 공식 칸에서는 다른 확장에 들어 있는 것도 빠진다. 그것은 품는 확장의 상세에 있다 ({@link Detail#parts})
     */
    public List<Item> rows(Tab tab) {
        return items(tab).stream().filter(i -> !hidden.getOrDefault(tab, Set.of()).contains(i.id) && (tab != Tab.OFFICIAL || !wholes.containsKey(i.id))).collect(Collectors.toList());
    }

    /** 이것을 품는 확장. 없으면 null */
    Item whole(Item i) { return i.entry != null && i.entry.official && wholes.containsKey(i.id) ? find(Tab.OFFICIAL, wholes.get(i.id)) : null; }

    private List<Item> parts(Item i) {
        if (i.entry == null || !i.entry.official || i.manifest == null) return List.of();
        return Depend.of(i.manifest).stream().filter(d -> i.id.equals(wholes.get(d.id()))).map(d -> find(Tab.OFFICIAL, d.id())).collect(Collectors.toList());
    }

    /**
     * 목록이 적은 대로 e 를 품는 확장이 줄로 보이고 e 에 기대는가. 아니면 e 를 제 줄로 보인다: 어디에서도 찾을 수 없는 확장이 생기지 않게.
     * 품는 확장이 더 새 앱을 바라 읽지 못할 때도 그렇다
     */
    private boolean holds(ExtensionEntry e) {
        for (ExtensionEntry w : view.official())
            if (w.id.equals(e.partOf)) {
                Manifest m = w.partOf == null ? read(w).manifest : null;
                return m != null && Depend.of(m).stream().anyMatch(d -> d.id().equals(e.id));
            }
        return false;
    }

    /** 지금 올릴 수 있는 것. 부품의 새 판은 쓰는 확장의 것으로 센다 */
    public List<Item> updates() { return rows(Tab.INSTALLED).stream().filter(i -> i.acts.contains(Act.UPDATE)).collect(Collectors.toList()); }

    /** 깔아 두었는데 목록에서 내려간 것 */
    public List<Item> gone() { return items(Tab.INSTALLED).stream().filter(i -> i.mark == Mark.GONE).collect(Collectors.toList()); }

    /** 그 칸의 그 확장. 없으면 null */
    public Item find(Tab tab, String id) {
        for (Item i : items(tab)) if (i.id.equals(id)) return i;
        return null;
    }

    /** 목록이 새것이 아닌 까닭. 새것이면 null */
    public IOException problem() { return view.problem; }

    // ================= 견주기 =================
    /**
     * 사람에게 보일 출처. 폰이 확인하지 못한 공식은 공식이 아니라 모르는 것이다.
     * 목록과 견줄 때는 기록의 말대로 본다: 그래야 공식 목록의 판으로 올리는 버튼이 나오고, 올리면 폰이 출처를 안다
     */
    private String origin(Records.Entry r) { return unsure.contains(r.id()) ? "" : r.origin(); }

    /** 그 기능을 쓰는 깔린 확장의 이름 ({@link AppFeatures#users} 와 같은 규칙) */
    private List<String> users(AppFeatures.Feature f) {
        return records.keySet().stream().map(placed::get).filter(r -> r.manifest != null && Fit.builtins(r.manifest).contains(f.id)).map(Read::name).collect(Collectors.toList());
    }

    private List<Item> listed(List<ExtensionEntry> entries) {
        return entries.stream().map(e -> {
            Records.Entry r = records.get(e.id);
            PhoneRecords.Entry l = r == null ? lost.get(e.id) : null;
            return r != null && Origin.continues(e, r.origin()) ? installed(r, e) : l != null && Origin.continues(e, l.origin()) ? gone(l, e) : missing(e, r);
        }).collect(Collectors.toList());
    }

    /**
     * 깔려 있지 않은 것.
     *
     * @param other 같은 id 로 다른 곳에서 깐 것. 없으면 null
     */
    private Item missing(ExtensionEntry e, Records.Entry other) {
        Read read = read(e);
        List<String> conflicts = read.manifest == null ? List.of() : conflicts(read.manifest);
        List<Act> acts = new ArrayList<>();
        String why = read.why;
        if (why == null && other != null) why = Texts.get(R.string.ext_dep_origin, e.id);
        else if (why == null && conflicts.isEmpty()) acts.add(Act.INSTALL);
        else if (why == null) {
            why = Texts.get(R.string.market_conflict, conflicts.stream().map(this::name).collect(Collectors.joining(", ")));
            if (conflicts.size() == 1) acts.add(Act.SWAP);   // 여럿이면 저마다 물을 것이 달라 하나씩 지우게 한다
        }
        return new Item(e.id, read, e.official, null, null, Mark.NONE, why, acts, e, conflicts, false);
    }

    /**
     * 우분투와 함께 기록까지 없어졌는데 다시 깔지 않은 것: 지울 것은 폰의 장부뿐이고, 목록에 있으면 목록의 판으로, 없으면 폰에 남긴 묶음으로 다시 깐다.
     *
     * @param e 그것을 잇는 목록의 항목. 없으면 null
     */
    private Item gone(PhoneRecords.Entry l, ExtensionEntry e) {
        String withdrawn = withdrawn(view, l.id(), l.version(), l.origin());
        if (withdrawn != null)
            return new Item(l.id(), named(new Read(null, l.id(), null), l.id(), l.origin(), l.digest()), l.origin(), l.version(), Mark.GONE, withdrawn, List.of(Act.REMOVE), null, false);
        Read next = named(e == null ? new Read(null, l.id(), null) : read(e), l.id(), l.origin(), l.digest());
        List<Act> acts = new ArrayList<>(List.of(Act.REMOVE));
        if (e != null && next.why == null && conflicts(next.manifest).isEmpty()) acts.add(0, Act.AGAIN);
        Read kept = acts.contains(Act.AGAIN) ? null : kept(l);
        if (kept != null) acts.add(0, Act.AGAIN);
        return new Item(l.id(), kept != null ? kept : next, l.origin(), l.version(), Mark.BROKEN, Texts.get(R.string.market_lost), acts, e, kept != null);
    }

    /** @param e 그것을 잇는 목록의 항목. 없으면 null */
    private Item installed(Records.Entry r, ExtensionEntry e) {
        Read now = placed.get(r.id());
        Catalog.Standing standing = standing(view, r.id(), r.version(), r.origin());
        List<Act> acts = new ArrayList<>(List.of(Act.REMOVE));
        String withdrawn = withdrawn(view, r.id(), r.version(), r.origin());
        if (withdrawn != null) return new Item(r.id(), now, origin(r), r.version(), Mark.GONE, withdrawn, acts, null, false);
        if (awaits(r))
            return new Item(r.id(), now, origin(r), r.version(), Mark.RESTING, Texts.get(r.ubuntu().equals("desktop") && device.ubuntu() != Fit.Ubuntu.DESKTOP ? R.string.market_awaits_desktop : R.string.market_awaits_answer), acts, e, false);
        boolean half = !r.installed() && !busy, off = lost.containsKey(r.id()), unmoved = off && r.onPhone(), gone = off && !unmoved, broken = half || gone || port.broken(r.id());
        // 목록이 다른 확장으로 이었다 (replaces, #216): 그 확장을 깔면 엔진이 이것을 이어받는다 (Extensions.adoptable)
        if (standing.kind == Catalog.Standing.Kind.UPDATE && !standing.next.id.equals(r.id()) && !broken && !unmoved) return replaced(r, now, standing.next);
        boolean higher = standing.kind == Catalog.Standing.Kind.UPDATE && standing.next.id.equals(r.id()) && !half;
        boolean same = !half && !higher && e != null && e.version.toString().equals(r.version()), asIs = same && e.sha256.equals(r.digest());
        // 태그 없는 저장소를 주소로 다시 더했다: 판 번호가 같아도 그때의 끝 커밋으로 바꾼다 (규격 2장)
        boolean moved = same && !asIs && e.untagged();
        Read next = higher ? read(standing.next) : moved ? read(e) : null;
        boolean fits = next != null && next.why == null, update = higher && fits;
        if (update) acts.add(0, Act.UPDATE);
        else if (moved && fits || (broken || unmoved) && asIs) acts.add(0, Act.AGAIN);
        PhoneRecords.Entry ours = !half && (broken || unmoved) && acts.size() == 1 ? new PhoneRecords(port.phone()).read().get(r.id()) : null;
        Read kept = ours != null && ours.digest().equals(r.digest()) ? kept(ours) : null;
        if (kept != null) acts.add(0, Act.AGAIN);
        String why = half ? Texts.get(R.string.ext_undo_later) : gone ? Texts.get(R.string.market_lost) : broken ? Texts.get(R.string.market_broken) : unmoved ? Texts.get(R.string.market_unmoved) : now.why != null ? now.why : higher && !update ? Texts.get(R.string.market_update_waits, next.why) : null;
        Mark mark = broken ? Mark.BROKEN : now.why != null ? Mark.RESTING : update ? Mark.UPDATE : Mark.INSTALLED;
        return new Item(r.id(), fits ? next : kept != null ? kept : now, origin(r), r.version(), mark, why, acts, update ? standing.next : e, kept != null);
    }

    /**
     * 공식 목록이 다른 확장(heir)으로 이은 깔린 확장 (#216). heir 를 아직 깔지 않았으면 '업데이트' 가 heir 를 깔고, 엔진이 이것의 설정과 파일을 넘겨받은 뒤 지운다.
     * 이미 깔았으면(이어받지 못하고 둘이 함께 깔린 것) 지우기만 권한다
     */
    private Item replaced(Records.Entry r, Read now, ExtensionEntry heir) {
        Read next = read(heir);
        String name = next.manifest != null ? Consent.name(next.manifest) : heir.id;
        if (records.containsKey(heir.id))
            return new Item(r.id(), now, origin(r), r.version(), Mark.INSTALLED, Texts.get(R.string.market_replaced_done, name), List.of(Act.REMOVE), null, false);
        if (next.why != null)
            return new Item(r.id(), now, origin(r), r.version(), Mark.INSTALLED, Texts.get(R.string.market_update_waits, next.why), List.of(Act.REMOVE), null, false);
        return new Item(r.id(), now, origin(r), r.version(), Mark.UPDATE, Texts.get(R.string.market_replaced, name), List.of(Act.UPDATE, Act.REMOVE), heir, false);
    }

    /** 기록은 홈에 남았지만 우분투가 바뀌며 없어졌고, 다시 깔지 아직 묻지 않았다 (규격 5.4). 거절했거나 못 깐 것은 '고장' 이다 */
    private boolean awaits(Records.Entry r) {
        if (!r.installed() || r.onPhone() || lost.containsKey(r.id()) || r.folder(port.guestRoot()).isDirectory()) return false;
        PhoneRecords.Entry kept = new PhoneRecords(port.phone()).read().get(r.id());
        return kept != null && kept.due() || !Records.settled(port.guestRoot());   // 방금 바뀌어 장부에 아직 옮기지 않은 때도
    }

    /** 깔 때 폰에 남긴 묶음을 읽은 것. 없거나 이 폰에 안 맞거나 깔린 것과 함께 쓸 수 없으면 null. 묶음의 해시는 깔 때 견준다 ({@link Offer#kept}) */
    private Read kept(PhoneRecords.Entry e) {
        if (e.digest().isEmpty()) return null;
        try {
            Read r = read(Files.readAllBytes(new File(new PhoneRecords(port.phone()).bundle(e.digest()), Bundle.MANIFEST).toPath()), e.id(), Origin.outside(e.origin()));
            return r.manifest != null && r.why == null && conflicts(r.manifest).isEmpty() ? r : null;
        } catch (IOException x) {
            Log.i(Extensions.TAG, e.id() + " 의 묶음이 폰에 없음");
            return null;
        }
    }

    /** 깔린 것과 목록의 사이. 파일로 넣은 것은 어느 목록의 것도 아니다 */
    private static Catalog.Standing standing(Catalog.View view, String id, String installed, String origin) {
        boolean official = origin.equals(Origin.OFFICIAL_TEXT);
        Repository from = Repository.of(origin);
        ExtVersion version = ExtVersion.of(installed);
        return version == null || !official && from == null ? Catalog.Standing.CURRENT : view.standing(id, version, from, official);
    }

    /** 공식 목록이 그 확장을 내렸으면 내린 까닭. 아니면 null */
    static String withdrawn(Catalog.View view, String id, String installed, String origin) {
        Catalog.Standing s = standing(view, id, installed, origin);
        return s.kind == Catalog.Standing.Kind.REMOVED ? UntrustedText.prose(local(s.removed.reason)) : null;
    }

    /** 깔린 것을 잇는 목록의 항목. 없으면 null */
    private ExtensionEntry entry(String id, String origin) {
        for (List<ExtensionEntry> list : List.of(view.official(), view.community()))
            for (ExtensionEntry e : list) if (e.id.equals(id) && Origin.continues(e, origin)) return e;
        return null;
    }

    /** 한쪽만 적어도 양쪽에 걸린다 (규격 3.4) */
    private List<String> conflicts(Manifest m) {
        List<String> mine = Manifest.strings(m.json(), "conflicts");
        return records.values().stream().filter(r -> !r.id().equals(m.id()) && (mine.contains(r.id()) || r.conflicts().contains(m.id()))).map(Records.Entry::id).collect(Collectors.toList());
    }

    /** 확장의 이름. 깔린(깔려 있던) 것도 목록에 있는 것도 아니면 id */
    String name(String id) {
        if (placed.containsKey(id)) return placed.get(id).name;
        PhoneRecords.Entry l = lost.get(id);
        if (l != null) return named(new Read(null, id, null), id, l.origin(), l.digest()).name;
        if (AppFeatures.Feature.carried(id) != null) return AppFeatures.Feature.carried(id).title();
        for (List<ExtensionEntry> list : List.of(view.official(), view.community())) for (ExtensionEntry e : list) if (e.id.equals(id)) return read(e).name;
        return id;
    }

    // ================= 읽기 =================
    private Read read(ExtensionEntry e) { return read(e.manifest.toString().getBytes(StandardCharsets.UTF_8), e.id, !e.official); }

    private Read placed(Records.Entry r) { return named(inPlace(r), r.id(), r.origin(), r.digest()); }

    private Read inPlace(Records.Entry r) {
        try {
            File folder = r.folder(port.guestRoot());
            Read read = read(Files.readAllBytes(new File(folder, Bundle.MANIFEST).toPath()), r.id(), Origin.outside(r.origin()));
            // 앱 0.5.4 에서 바꾼 이름을 쓰는 옛 판 (#201): 돌리지 않고 업데이트를 권한다. 옛 manifest 는 지금 규격에 맞지 않을 수 있다
            if (OldNamesInBundle.find(folder.toPath(), r.digest()) != null) return new Read(read.manifest, read.name, Texts.get(R.string.market_needs_update));
            return read;
        } catch (IOException e) {
            Log.w(Extensions.TAG, "깔린 " + r.id() + " 의 manifest 를 읽지 못함", e);
            return new Read(null, r.id(), null);   // 까는 중이거나 우분투가 바뀌었다. 무엇이 문제인지는 기록의 상태가 말한다
        }
    }

    /**
     * 이름을 읽지 못한 것에 아는 이름을 준다: 깔 때 폰에 남긴 묶음의 것, 없으면 그것을 잇는 목록의 것. 둘 다 없으면 id 그대로다.
     * 이름만 준다: 나머지는 지금 있는 것이 아니다
     */
    private Read named(Read r, String id, String origin, String digest) {
        if (r.manifest != null || !r.name.equals(id)) return r;
        String name = id;
        if (digest != null && !digest.isEmpty()) {
            try {
                name = read(Files.readAllBytes(new File(new PhoneRecords(port.phone()).bundle(digest), Bundle.MANIFEST).toPath()), id, Origin.outside(origin)).name;
            } catch (IOException e) { Log.i(Extensions.TAG, id + " 의 묶음이 폰에 없음"); }
        }
        ExtensionEntry e = name.equals(id) ? entry(id, origin) : null;
        return new Read(null, e == null ? name : read(e).name, r.why);
    }

    private Read read(byte[] json, String id, boolean outside) {
        String name = id;
        try {
            Object o = StrictJson.parse(json);
            ManifestReader.Head head = reader.head(o);
            name = UntrustedText.name(local(head.name()), id);
            ShownText misfit = Fit.head(head, device);
            if (misfit != null) return new Read(null, name, misfit.get());
            Manifest m = reader.full(o);
            misfit = Fit.trusted(m, outside);
            if (misfit == null) misfit = Fit.phone(m, device);
            return new Read(m, name, misfit == null ? null : misfit.get());
        } catch (BadManifestException e) {
            Log.w(Extensions.TAG, id + " 의 manifest 가 규격에 맞지 않음", e);
            return new Read(null, name, Fit.BROKEN.get());
        }
    }

    private static String local(Object text) { return Manifest.localized(text, Texts.locale().getLanguage()); }

    /** 목록에 있는 여러 언어 글. 꼴을 검사하지 않은 것이다 */
    private static String local(JSONObject text) {
        String here = text.optString(Texts.locale().getLanguage());
        return here.isEmpty() ? text.optString("en") : here;
    }

    // ================= 상세 =================
    public Detail detail(Item i) {
        if (i.feature != null) {
            List<String> facts = new ArrayList<>(List.of(Texts.get(R.string.market_author, i.author), Texts.get(R.string.market_source_app), Texts.get(R.string.market_needs, i.feature.needs())));
            if (i.installed != null) facts.add(1, Texts.get(R.string.market_version_installed, i.installed));
            return new Detail(i, null, facts, i.feature.about(), List.of(), List.of(), null, List.of(), List.of());
        }
        Manifest m = i.manifest;
        String warning = i.mark == Mark.GONE ? Texts.get(R.string.market_gone, i.why) : i.official ? null : unchecked(i);
        List<String> facts = new ArrayList<>();
        if (!i.author.isEmpty()) facts.add(Texts.get(R.string.market_author, i.author));
        facts.add(i.installed == null ? Texts.get(R.string.market_version, i.version())
                : i.installed.equals(i.version()) ? Texts.get(R.string.market_version_installed, i.installed) : Texts.get(R.string.market_version_update, i.installed, i.version()));
        if (i.entry != null && !"".equals(i.origin)) facts.add(Texts.get(i.official ? R.string.market_source_official : R.string.market_source, UntrustedText.word(i.entry.repository.toString())));
        if (i.made) facts.add(Texts.get(R.string.market_source_made));
        if (i.entry != null && i.entry.untagged()) facts.add(Texts.get(R.string.market_untagged, i.entry.commit.substring(0, 7)));
        if (m == null) return new Detail(i, warning, facts, "", List.of(), List.of(), whole(i), List.of(), List.of());
        facts.add(Texts.get(R.string.market_license, UntrustedText.name((String) m.json().get("license"), "—")));
        if (!m.ubuntu().equals("none")) facts.add(Texts.get(m.ubuntu().equals("desktop") ? R.string.market_needs_desktop : R.string.market_needs_ubuntu));
        List<Choice> choices = new ArrayList<>();
        List<String> needs = new ArrayList<>();
        for (Depend d : Depend.of(m)) {
            if (!d.optional()) needs.add(name(d.id()));
            else if (i.installed == null && !records.containsKey(d.id()) && listed(d.id(), i.entry) && fits(d.id())) choices.add(new Choice(d.id(), name(d.id())));
        }
        if (!needs.isEmpty()) facts.add(Texts.get(R.string.market_depends, String.join(", ", needs)));
        List<String> adds = new ArrayList<>();
        adds(adds, m, "tiles", R.string.market_tiles);
        adds(adds, m, "widgets", R.string.market_widgets);
        adds(adds, m, "themes", R.string.market_themes);
        if (!adds.isEmpty()) facts.add(String.join(" · ", adds));
        Object about = m.json().get("description");
        return new Detail(i, warning, facts, about == null ? "" : UntrustedText.prose(local(about)), Consent.groups(m, i.official, i.official || AppFeatures.opens(i.origin, device.debug()), Origin.FILE.text().equals(i.origin)), choices, whole(i), parts(i), components(i));
    }

    private static void adds(List<String> out, Manifest m, String field, int text) { if (!m.items(field).isEmpty()) out.add(Texts.get(text, m.items(field).size())); }

    /** 함께 깔 수 있는가: {@link CatalogOffers} 가 찾을 자리에 있다 */
    private boolean listed(String id, ExtensionEntry root) { return root != null && new CatalogOffers(view, root, e -> { throw new IOException("마켓은 받지 않는다"); }).has(id); }

    private boolean fits(String id) {
        Item i = find(Tab.OFFICIAL, id);
        if (i == null) i = find(Tab.COMMUNITY, id);
        return i == null || i.why == null;
    }

    private static String unchecked(Item i) {
        if (i.made) return Texts.get(R.string.ext_unchecked_made);
        if (i.installed != null && i.origin.isEmpty()) return Texts.get(R.string.ext_unchecked_unknown);
        Repository from = i.installed == null ? i.entry.repository : Repository.of(i.origin);
        return from == null ? Texts.get(R.string.ext_unchecked_file) : Texts.get(R.string.ext_unchecked, UntrustedText.word(from.owner));
    }
}
