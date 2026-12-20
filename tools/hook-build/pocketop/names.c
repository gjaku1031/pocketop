// Pocketop 의 새 파일 (DroidDeck 에 없음). 앱의 이름 찾기 소켓이 없거나 답하지 않을 때(DNS_RETRY) 망 없이 답할 수 있는 이름만 답한다.
// 목록: docs/UPSTREAM.md U-15 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// 새 훅(DroidDeck#4013)은 이름을 모두 <rootfs>/run/nscd/socket 에 묻고, 소켓이 없으면 localhost 까지 EAI_AGAIN 이었다:
// 앱의 소켓이 다시 열리기 전의 짧은 틈(소켓 파일이 지워짐, rootfs 를 바꿔 넣음, 앱 프로세스가 바뀜)에 localhost 로 붙는 프로그램이 멈췄다.
// - rootfs 의 /etc/hosts 에 있는 이름: 그 주소 (glibc 의 files 와 같이 처음부터 끝까지, 주소 32개까지)
// - 그래도 없고 localhost 또는 *.localhost 면 127.0.0.1 과 ::1 (RFC 6761 6.3)
// 소켓이 답하면(HIT·MISS) 여기는 쓰이지 않는다: 앱도 hosts 를 먼저 본다 (GuestNames). 없으면 그대로 DNS_RETRY 라 EAI_AGAIN 이다.
// patches/pocketop-names.patch 가 net.c 의 guest_dns.h 다음에 넣고 dns_lookup 에서 부른다. 시험은 test/names-test.sh.

static int pocketop_name_is(const char *word, size_t word_len, const char *name, size_t name_len) {
    while (word_len && word[word_len - 1] == '.') word_len--;
    return word_len == name_len && strncasecmp(word, name, name_len) == 0;
}

static void pocketop_name_add(struct guest_dns_address *out, int *count, int family, const void *bytes) {
    if (*count >= GUEST_DNS_MAX_ADDRS) return;
    out[*count].family = family;
    memset(out[*count].bytes, 0, sizeof(out[*count].bytes));
    memcpy(out[*count].bytes, bytes, family == AF_INET ? 4 : 16);
    (*count)++;
}

static int pocketop_names_offline(const char *name, struct guest_dns_address *out, int *count) {
    *count = 0;
    size_t name_len = strnlen(name, 1024);
    while (name_len && name[name_len - 1] == '.') name_len--;
    if (!name_len || name_len >= 1024) return DNS_RETRY;

    char path_buf[PATH_MAX];
    const char *path = rewrite_path("/etc/hosts", path_buf, sizeof(path_buf));
    FILE *f = path ? fopen(path, "re") : NULL;
    if (f) {
        char line[1024];
        while (fgets(line, sizeof(line), f)) {
            char *hash = strchr(line, '#');
            if (hash) *hash = 0;
            char *save = NULL, *addr = strtok_r(line, " \t\r\n", &save);
            if (!addr) continue;
            unsigned char bytes[16];
            int family = inet_pton(AF_INET, addr, bytes) == 1 ? AF_INET : inet_pton(AF_INET6, addr, bytes) == 1 ? AF_INET6 : 0;
            if (!family) continue;
            for (char *w = strtok_r(NULL, " \t\r\n", &save); w; w = strtok_r(NULL, " \t\r\n", &save)) {
                if (!pocketop_name_is(w, strlen(w), name, name_len)) continue;
                pocketop_name_add(out, count, family, bytes);
                break;
            }
        }
        fclose(f);
    }
    if (!*count) {
        static const char suffix[] = ".localhost";
        size_t sl = sizeof(suffix) - 1;
        if (pocketop_name_is("localhost", 9, name, name_len) ||
            (name_len > sl && strncasecmp(name + name_len - sl, suffix, sl) == 0)) {
            static const unsigned char v4[4] = {127, 0, 0, 1}, v6[16] = {[15] = 1};
            pocketop_name_add(out, count, AF_INET, v4);
            pocketop_name_add(out, count, AF_INET6, v6);
        }
    }
    return *count ? DNS_HIT : DNS_RETRY;
}
