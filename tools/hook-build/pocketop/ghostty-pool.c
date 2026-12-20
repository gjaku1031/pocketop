// Pocketop: 상류에 없는 Pocketop 의 고침 (F-155). 터미널(ghostty)이 색을 한꺼번에 많이 묻는 프로그램을 처음 띄울 때 드물게 죽는 것을 막는다.
// 목록: docs/UPSTREAM.md U-13 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-60-ghostty-pool.patch 가 부르는 줄을 단다 (pidfd.c 바로 뒤: 그 함수를 쓴다).
//
// 왜: ghostty 1.3.x 는 셸에 보낼 글을 64바이트 칸에 담아 줄 세우고, 칸은 돌려쓴다 (src/datastruct/segmented_pool.zig). 32칸이 다 차면
//   두 배로 늘리는데, 그때 줄의 맨 앞이 0번 칸이 아니면 새 32칸을 쓴 뒤 **아직 줄에 있는 0번 칸을 다시 내준다**. 줄이 끊겨 답을 잃고,
//   epoll 을 쓸 때는 죽은 등록이 남아 빈 줄을 꺼내다 죽는다 (널에서 0x108, libxev 의 queue.zig pop). 어떤 터미널 프로그램은 뜰 때 256색을
//   한꺼번에 물어 답 260개쯤이 밀리므로 새로 뜬 ghostty 의 첫 붙기에서 난다. 안드로이드는 io_uring 을 막아 늘 epoll 이다.
// 어떻게: 두 배(lsl #1)를 네 배(lsl #2)로 바꾼다. 늘린 뒤 쓸 수 있다고 세는 수는 원래 길이 그대로라, 새 칸(원래 길이의 세 배)을 다 쓰고
//   0번으로 돌아올 때는 적어도 두 배만큼이 이미 나간 뒤다: 늘릴 때 줄에 있던 칸(많아야 원래 길이)은 모두 비어 있다. 몇 번을 늘려도 같다.
//   자리는 칸 모음 둘(쓰기 요청, 64바이트 글)마다 둘씩 넷이다: 늘릴 크기를 셈하는 곳과, 새 메모리를 받은 뒤 다시 셈하는 곳.
//   넷은 모두 바뀌거나 하나도 안 바뀐다: 길이만 네 배가 되고 할당이 두 배로 남으면 받지 않은 메모리를 쓴다.
//   아는 꼴이 아니면 아무것도 바꾸지 않고 로그에 한 줄 남긴다.
// ghostty 1.4.0 은 이 모음을 없앴다 (ghostty-org/ghostty#13659): 꾸러미에 적힌 판이 1.4 이상이면 꼴이 없어도 조용히 지나간다.
// 우분투의 ghostty 가 1.4 로 오르면 이 파일과 패치를 지운다. 시험은 test/ghostty-pool-test.sh.

#if !defined(DDNATV_HOST_TEST) && defined(__aarch64__)
#define DGPOOL_LSL1 0xd37ff909u // lsl x9, x8, #1
#define DGPOOL_LSL2 0xd37ef509u // lsl x9, x8, #2
// 둘째 자리는 첫째 자리 뒤 이 명령 수 안에 있다 (우분투의 1.3.0~us1-0ubuntu1.2 는 82 와 99)
#define DGPOOL_NEAR 160

// `len * 2` 뒤에 std.SegmentedList(…, 32) 가 칸 수를 조각 수로 바꾸는 셈이 이어지는 자리
static int dgpool_grow_at(const uint32_t *insn) {
    return insn[0] == DGPOOL_LSL1 && insn[1] == 0x9100812au // add x10, x9, #0x20
        && insn[2] == 0xdac0114bu                          // clz x11, x10
        && insn[3] == 0xd240156cu;                         // eor x12, x11, #0x3f
}

// 실행 파일에 적힌 우분투 꾸러미의 판 (.note.package 의 "version":"1.3.0~us1-…"). 없으면 빈 글
static int dgpool_version_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    static const char key[] = "\"version\":\"";
    char *out = data; // 64바이트
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) *ph = &info->dlpi_phdr[i];
        if (ph->p_type != PT_NOTE) continue;
        const char *note = (const char *)(info->dlpi_addr + ph->p_vaddr), *end = note + ph->p_memsz;
        const char *at = memmem(note, ph->p_memsz, key, sizeof(key) - 1);
        if (!at) continue;
        at += sizeof(key) - 1;
        size_t n = 0;
        while (at + n < end && n < 63 && at[n] && at[n] != '"') n++;
        memcpy(out, at, n);
        out[n] = 0;
        break;
    }
    return 1; // 첫 항목 = 주 실행 파일만
}

// 이 모음이 없는 판(1.4 이상)이라고 적혀 있나. 모르면 아니라고 본다
static int dgpool_gone(const char *version) {
    int major = 0, minor = 0;
    return sscanf(version, "%d.%d", &major, &minor) == 2 && (major > 1 || (major == 1 && minor >= 4));
}

__attribute__((constructor(106))) static void dgpool_init(void) {
    int saved_errno = errno;
    const char *name = strrchr(g_real_exe, '/');
    if (!name || strcmp(name + 1, "ghostty") != 0) goto out;
    struct dpidfd_text t = {0};
    dl_iterate_phdr(dpidfd_text_cb, &t);
    const uint32_t *text = (const uint32_t *)t.lo;
    size_t words = (t.hi - t.lo) / 4;
    uintptr_t sites[4];
    int grows = 0, n = 0;
    for (size_t i = 0; i + 4 <= words; i++) {
        if (!dgpool_grow_at(&text[i])) continue;
        size_t again = 0;
        int count = 0;
        for (size_t j = i + 4; j < words && j < i + DGPOOL_NEAR && !(j + 4 <= words && dgpool_grow_at(&text[j])); j++)
            if (text[j] == DGPOOL_LSL1) { again = j; count++; }
        if (++grows > 2 || count != 1) { n = 0; break; }
        sites[n++] = (uintptr_t)&text[i];
        sites[n++] = (uintptr_t)&text[again];
    }
    if (n != 4) {
        char version[64] = "";
        dl_iterate_phdr(dgpool_version_cb, version);
        if (grows || !dgpool_gone(version))
            fprintf(stderr, "ddnatv: ghostty(판 %s)의 쓰기 칸을 늘리는 자리를 찾지 못해 그대로 둔다 (%d): 머신에 붙을 때 드물게 죽을 수 있다\n",
                    version[0] ? version : "모름", grows);
        goto out;
    }
    const uint32_t insns[4] = {DGPOOL_LSL2, DGPOOL_LSL2, DGPOOL_LSL2, DGPOOL_LSL2};
    // 자리는 주소 차례다. 첫 자리의 쪽부터 끝 자리의 쪽까지 한 덩어리로
    size_t size = (size_t)sysconf(_SC_PAGESIZE);
    uintptr_t page = sites[0] & ~(uintptr_t)(size - 1);
    size_t span = (sites[3] & ~(uintptr_t)(size - 1)) + size - page;
    if (dpidfd_patch_page(page, span, sites, insns, n) != 0)
        fprintf(stderr, "ddnatv: ghostty 의 쓰기 칸 늘리기를 고치지 못해 그대로 둔다: %s\n", strerror(errno));
out:
    errno = saved_errno;
}
#endif
