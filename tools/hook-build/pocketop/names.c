// Pocketop 의 새 파일 (DroidDeck 에 없음). 앱의 이름 찾기 소켓이 없거나 답하지 않을 때(DNS_RETRY) localhost 만 망 없이 답한다.
// 목록: docs/UPSTREAM.md U-15 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// 훅(DroidDeck#4013)은 이름을 <rootfs>/run/nscd/socket 에 묻고, 소켓이 없으면 localhost 까지 EAI_AGAIN 이었다:
// 앱의 소켓이 다시 열리기 전의 짧은 틈(소켓 파일이 지워짐, rootfs 를 바꿔 넣음, 앱 프로세스가 바뀜)에 localhost 로 붙는 프로그램이 멈췄다.
// /etc/hosts 는 이제 상류가 소켓보다 먼저 읽는다 (DroidDeck#4466, /etc/nsswitch.conf 의 차례대로). 그래서 여기는 hosts 에 없는 것만 본다:
// - localhost 또는 *.localhost 는 127.0.0.1 과 ::1 (RFC 6761 6.3)
// 소켓이 답하면(HIT·MISS) 여기는 쓰이지 않는다. 다른 이름은 그대로 DNS_RETRY 라 EAI_AGAIN 이다.
// patches/pocketop-names.patch 가 net.c 의 guest_dns.h 다음에 넣고 dns_lookup 에서 부른다. 시험은 test/names-test.sh.

static int pocketop_names_offline(const char *name, struct guest_dns_address *out, int *count) {
    static const char suffix[] = ".localhost";
    const size_t sl = sizeof(suffix) - 1;
    *count = 0;
    size_t len = strnlen(name, 1024);
    while (len && name[len - 1] == '.') len--;
    int local = (len == sl - 1 && strncasecmp(name, suffix + 1, len) == 0) ||
                (len > sl && len < 1024 && strncasecmp(name + len - sl, suffix, sl) == 0);
    if (!local) return DNS_RETRY;
    out[0] = (struct guest_dns_address){.family = AF_INET, .bytes = {127, 0, 0, 1}};
    out[1] = (struct guest_dns_address){.family = AF_INET6, .bytes = {[15] = 1}};
    *count = 2;
    return DNS_HIT;
}
