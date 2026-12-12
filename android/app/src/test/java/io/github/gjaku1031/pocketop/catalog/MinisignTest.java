package io.github.gjaku1031.pocketop.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.SignatureException;
import java.util.List;

/** 서명 확인. 아래 값은 minisign 2.0.1 이 만든 것이다 (한 번 쓰고 버린 키) */
class MinisignTest {
    private static final String KEY = "RWR2UD3tXwflI+I1dPdPshwPeW0xK/HHqQPVtQOJeNL7HzrCM9uL1bul";
    private static final byte[] FILE = utf8("{\"format\":1,\"extensions\":[]}\n");
    private static final String COMMENT = "timestamp:1796762692\tfile:index.json";
    private static final String SIGNATURE = "untrusted comment: signature from minisign secret key\n"
            + "RUR2UD3tXwflI0nB36pepQpo7eEQ7yzpu0gaM8zKac/Bc83wbj9y9N0/n8S78nIMxv70N85NubNfkcLLrGV90uv+NY9Rck6r9Qw=\n"
            + "trusted comment: " + COMMENT + "\n"
            + "whIhQ3fF13FJJWys+y90TAOIVNvrXOYJf0vNHfVWF//zXXjWeoT1B/lrNUtrqtYJ4f8drn8g0JLllgzmDtDyCQ==\n";
    /** 같은 키, 해시하지 않고 서명하는 옛 꼴 (-S -l) */
    private static final String LEGACY = "untrusted comment: signature from minisign secret key\n"
            + "RWR2UD3tXwflIysohXqhWfj5rESpE2j3fAJ1k+Uf0LlHQ4vj3jMGZd7NjuqLZ1wr7Eu0X8lWf7vQMF3bejzNC654vwP7+j5cOgA=\n"
            + "trusted comment: " + COMMENT + "\n"
            + "5kf9jWvAdZnTMV8JfdjFvZpPUaXnSj+N/p1d2LoW1DDy5CXpmtrscdlkgFOvg4f2NCM+aoiCEYmUGh7Pv4tlBw==\n";

    private static byte[] utf8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    private static void refused(byte[] file, String signature, List<String> keys) {
        assertThrows(SignatureException.class, () -> Minisign.verify(file, utf8(signature), keys));
    }

    @Test void 진짜_minisign_의_서명을_확인한다() throws SignatureException {
        assertEquals(COMMENT, Minisign.verify(FILE, utf8(SIGNATURE), List.of(KEY)));
        assertEquals(COMMENT, Minisign.verify(FILE, utf8(SIGNATURE.replace("\n", "\r\n")), List.of(KEY)));
    }

    @Test void 키를_바꾸는_동안에는_둘_가운데_맞는_키로_확인한다() throws SignatureException {
        assertEquals(COMMENT, Minisign.verify(FILE, utf8(SIGNATURE), List.of(new TestSigner(1).publicKey(), KEY)));
    }

    @Test void 시험의_서명기도_같은_꼴이다() throws SignatureException {
        TestSigner s = new TestSigner(7);
        assertEquals("글", Minisign.verify(FILE, s.sign(FILE, "글"), List.of(s.publicKey())));
    }

    @Test void 내용이_한_글자라도_다르면_거절한다() {
        refused(utf8("{\"format\":1,\"extensions\":[] }\n"), SIGNATURE, List.of(KEY));
        refused(new byte[0], SIGNATURE, List.of(KEY));
    }

    @Test void trusted_comment_를_고치면_거절한다() {
        refused(FILE, SIGNATURE.replace("1796762692", "1896762692"), List.of(KEY));
    }

    @Test void 모르는_키의_서명을_거절한다() {
        refused(FILE, SIGNATURE, List.of());
        refused(FILE, SIGNATURE, List.of(new TestSigner(1).publicKey()));
    }

    @Test void 키_번호만_같고_다른_키면_거절한다() {
        TestSigner ours = new TestSigner(1), liar = new TestSigner(2, 1);
        refused(FILE, new String(liar.sign(FILE, COMMENT), StandardCharsets.UTF_8), List.of(ours.publicKey()));
    }

    @Test void 앱의_공개키가_틀린_값이면_죽지_않고_거절한다() {
        refused(FILE, SIGNATURE, List.of("RWR2UD3tXwflI+I1dPdPshwPeW0xK/HHqQPVtQOJeNL7HzrCM9uL1aaa"));
    }

    @Test void 옛_서명_방식을_거절한다() { refused(FILE, LEGACY, List.of(KEY)); }

    @Test void 꼴이_깨진_서명을_거절한다() {
        refused(FILE, "", List.of(KEY));
        refused(FILE, "하나\n둘\n셋\n넷\n", List.of(KEY));
        refused(FILE, SIGNATURE.replace("trusted comment: t", "comment: t"), List.of(KEY));
        refused(FILE, SIGNATURE.replace("DtDyCQ==", ""), List.of(KEY));
    }
}
