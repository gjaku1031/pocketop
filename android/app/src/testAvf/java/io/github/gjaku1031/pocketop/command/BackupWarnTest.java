package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

/** 백업의 허용 창: 한 줄에 문장이 둘이면 뒤의 것도 마침표로 끝난다. 아니면 다음 줄과 이어 읽힌다 */
class BackupWarnTest {
    @Test void 문장이_둘인_줄은_마침표로_끝난다() {
        for (String language : new String[] {"ko", "en"}) {
            TestTexts.use(language);
            for (String text : new String[] {Texts.get(R.string.backup_export_warn), Texts.get(R.string.backup_import_warn, "a", "b")})
                for (String line : text.split("\n+")) assertTrue(!line.contains(". ") || line.endsWith("."), line);
        }
    }
}
