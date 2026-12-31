package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.backup.ImportReport;
import io.github.gjaku1031.pocketop.backup.ImportResults;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** 가져오기 뒤의 명령: 결과 보기, 적힌 꾸러미 깔기. 결과 화면({@code ImportResultActivity})의 단추도 이것을 부른다 */
public final class ImportCommands {
    private static volatile Supplier<ImportResults> results;

    private ImportCommands() { }

    /**
     * 결과를 둔 자리를 꽂는다.
     *
     * @param r 이 폰의 것을 주는 것
     */
    public static void use(Supplier<ImportResults> r) { results = r; }

    private static ImportReport last() { return results == null ? null : results.get().last(); }

    /** 확인이 고른 것: 허용 창에 보인 바로 그것을 깐다 */
    private record Chosen(ImportReport report, List<String> skip) { }

    /** skip 은 빈칸으로 나눈다: 주소에는 빈칸이 없다. 여러 주소인 저장소는 첫 주소로 고른다 */
    private static String choose(Call call) {
        ImportReport r = last();
        if (r == null || !r.waiting()) return Texts.get(R.string.import_nothing);
        String skip = call.str("skip").trim();
        List<String> out = new ArrayList<>();
        // 잘못 적은 주소를 지나가면 빼려던 저장소가 들어간다
        for (String w : skip.isEmpty() ? new String[0] : skip.split("\\s+")) {
            List<String> found = r.addresses().stream().filter(a -> a.split(" ")[0].equals(w)).collect(Collectors.toList());
            if (found.isEmpty()) return Texts.get(R.string.import_no_such_source, w);
            out.addAll(found);
        }
        call.keep(new Chosen(r, out));
        return null;
    }

    private static String warning(Call call) {
        Chosen c = (Chosen) call.kept();
        ImportReport r = c.report();
        List<String> add = new ArrayList<>(r.addresses());
        add.removeAll(c.skip());
        String text = Texts.get(R.string.import_packages_warn, r.packages().size(), String.join(", ", r.packages()));
        return add.isEmpty() ? text : text + "\n\n" + Texts.get(R.string.import_sources_warn, String.join("\n", add));
    }

    static void add(Commands cs) {
        cs.add(Command.of("backup_result", Texts.get(R.string.cmd_import_result_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_import_result_desc))
                .body(call -> {
                    ImportReport r = last();
                    return r == null ? Reply.fail(Texts.get(R.string.import_nothing)) : Reply.ok(r.text(true));
                }));
        cs.add(Command.of("backup_packages", Texts.get(R.string.cmd_import_packages_title)).dangerous()
                .desc(Texts.get(R.string.cmd_import_packages_desc))
                .optNamed("skip", Texts.get(R.string.cmd_import_packages_skip))
                .task()
                .check(ImportCommands::choose)
                .warn(ImportCommands::warning)
                .body(call -> {
                    Chosen c = (Chosen) call.kept();
                    return Reply.ok(results.get().install(c.report(), c.skip(), call::progress).text(false));
                }));
    }
}
