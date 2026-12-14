package io.github.gjaku1031.pocketop.extension;

import java.io.IOException;
import java.util.List;

/** manifest 나 묶음이 규격에 맞지 않음. 화면에는 "확장에 오류가 있어요" 만 내고, 무엇이 틀렸는지는 로그와 개발자에게 간다 */
class BadManifestException extends IOException {
    final transient List<Problem> problems;

    BadManifestException(List<Problem> problems) {
        super(problems.toString());
        this.problems = List.copyOf(problems);
    }

    BadManifestException(String rule, String text) { this(List.of(new Problem("/", rule, text))); }

    /** 묶음이 상한을 넘음. 파일에서 고른 것은 이 까닭을 사람에게 말한다 ({@link PickedFile}) */
    static final class TooBig extends BadManifestException {
        TooBig(String text) { super("bundle", text); }
    }
}
