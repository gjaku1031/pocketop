package io.github.gjaku1031.pocketop.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** 앱이 쓰는 그 목록({@link Catalogs#signed})은 앱에 박은 키로 서명한 것만 받는다. release 로 빌드한 코드에서도 돈다 (:app:testReleaseUnitTest) */
class ReleaseKeyTest {
    @TempDir Path tmp;
    private final TestCatalog list = new TestCatalog();

    @BeforeEach void publish() throws Exception {
        list.official(Map.of("id", "ssh", "version", "1.0.0"), "https://github.com/example/ssh", "", "a".repeat(40), "b".repeat(64));
    }

    private static InputStream none(Repository r) { throw new AssertionError("목록만 받아야 함"); }

    @Test void 시험_키로_서명한_목록은_통하지_않는다() throws Exception {
        assertEquals(1, list.received(tmp.resolve("known").toFile()).official().size(), "그 키를 아는 목록이면 받는다");
        Catalog.View v = Catalogs.signed(list.source(ReleaseKeyTest::none), tmp.resolve("app").toFile()).refresh();
        assertEquals(CatalogFailure.Reason.SIGNATURE, assertInstanceOf(CatalogFailure.class, v.problem).reason);
        assertEquals(List.of(), v.official());
    }

    /** 키 번호는 비밀이 아니다: 앱의 키와 같은 번호를 적어도 서명이 맞지 않는다 */
    @Test void 앱의_키_번호를_베껴도_통하지_않는다() throws Exception {
        for (String key : IndexKeys.OFFICIAL) {
            TestCatalog copied = new TestCatalog(new TestSigner(1, java.util.Arrays.copyOfRange(Base64.getDecoder().decode(key), 2, 10)));
            copied.official(Map.of("id", "ssh", "version", "1.0.0"), "https://github.com/example/ssh", "", "a".repeat(40), "b".repeat(64));
            assertEquals(1, copied.received(tmp.resolve("known").toFile()).official().size());
            Catalog.View v = Catalogs.signed(copied.source(ReleaseKeyTest::none), tmp.resolve("app").toFile()).refresh();
            assertEquals(CatalogFailure.Reason.SIGNATURE, assertInstanceOf(CatalogFailure.class, v.problem).reason);
            assertEquals(List.of(), v.official());
        }
    }

    /** 앞서 시험 키로 받아 둔 파일이 폰에 남아 있어도 (개발 중에 키를 바꿔 빌드한 폰) */
    @Test void 시험_키로_받아_둔_캐시도_쓰지_않는다() throws Exception {
        list.received(tmp.resolve("same").toFile());
        assertEquals(List.of(), Catalogs.signed(list.source(ReleaseKeyTest::none), tmp.resolve("same").toFile()).view().official());
    }
}
