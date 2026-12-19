package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.mcp.Phone;

import java.util.ArrayList;
import java.util.List;

/** 명령 시험의 폰 모달: 미리 정한 답을 주고 무엇을 물었는지 적는다 */
final class FakePhone implements Phone {
    volatile boolean allow;
    final List<String> asked = new ArrayList<>();

    @Override public synchronized boolean approve(String title, String message) { asked.add("approve " + title); return allow; }

    @Override public synchronized char[] secret(String title, String hint) { asked.add("secret " + title); return null; }
}
