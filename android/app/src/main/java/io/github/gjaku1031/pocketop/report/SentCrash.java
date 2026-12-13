package io.github.gjaku1031.pocketop.report;

/**
 * 보낸 크래시 보고 하나 (#23).
 * @param id   서버가 준 보고 번호. 이것을 알면 지울 수 있다
 * @param kind java 나 native
 * @param at   크래시가 난 때
 * @param sent 보낸 때 (모두 epoch ms)
 */
public record SentCrash(String id, String kind, long at, long sent) { }
