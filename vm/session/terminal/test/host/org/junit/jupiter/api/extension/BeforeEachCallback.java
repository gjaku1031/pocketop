package org.junit.jupiter.api.extension;

/** 앱의 시험이 쓰는 글(TestTexts)을 JUnit 없이 짓는 껍데기 */
public interface BeforeEachCallback {
    void beforeEach(ExtensionContext c);
}
