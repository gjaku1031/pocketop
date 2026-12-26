// Pocketop: 상류에 없는 Pocketop 의 고침 (F-115). 게스트 프로그램의 gettext 가 번역을 게스트에서 찾게 한다.
// 목록: docs/UPSTREAM.md U-05 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-121-gettext.patch 가 넣는 줄을 단다.
//
// 왜: glibc 는 .mo 를 안쪽의 open 으로 열어 훅의 open 을 지나지 않는다. /usr/share/locale 을 안드로이드의 루트에서 찾으니
//   번역 파일이 깔려 있어도 모든 글이 영어다 (로캘과 gconv 는 LOCPATH·GCONV_PATH 로 이미 풀었는데 gettext 에는 그런 변수가 없다).
// 어떻게: 번역 폴더를 정하는 함수(bindtextdomain)를 받아 게스트 폴더의 진짜 자리를 glibc 에 준다. 부른 쪽에는 준 이름 그대로 답한다.
//   - 폴더를 정하지 않은 domain 은 glibc 안에 박힌 /usr/share/locale 을 쓴다: textdomain 이 부를 때 정해 준다.
//     정하지도 textdomain 하지도 않고 dgettext 만 부르는 domain 은 남는다. 셸 스크립트가 쓰는 gettext 명령이 그렇다:
//     TEXTDOMAINDIR 이 있으면 그 폴더를 정하므로, 시작할 때 이 변수에 기본 폴더를 넣어 준다 (있으면 그대로).
//   - glibc 자신의 글(strerror 등, domain "libc")은 시작할 때 정한다.
//   - 우분투의 glibc 는 폴더에 .mo 가 없으면 /usr/share/locale-langpack 을 본다 (language-pack 이 거기 깐다: GTK, coreutils …).
//     그 이름도 박혀 있으므로, 쓸 말의 .mo 가 거기에만 있으면 처음부터 그 폴더를 준다.
// glibc 가 번역 폴더의 앞자리를 바꾸는 변수를 갖게 되면 이 파일과 패치를 지운다. 시험은 test/gettext-test.sh.

#if !defined(DDNATV_HOST_TEST)
#define DGT_DEFAULT "/usr/share/locale"
#define DGT_LANGPACK "/usr/share/locale-langpack"

// 부른 쪽이 준 폴더 이름: 물으면(dir == NULL) 이것으로 답한다. 답한 글은 부른 쪽이 들고 있으므로 놓아주지 않는다.
// 같은 domain 이 여럿이면 앞의 것이 지금 폴더다. 전에 준 폴더를 다시 주면 있던 것을 앞으로 옮긴다 (번갈아 바꿔도 늘지 않는다)
struct dgt_bound { struct dgt_bound *next; char *dir; char domain[]; };   // dir 은 domain 바로 뒤에 있다
static struct dgt_bound *g_dgt_bound = NULL;
static pthread_mutex_t g_dgt_lock = PTHREAD_MUTEX_INITIALIZER;

// 다른 스레드가 잠금을 쥔 순간 fork 하면 자식에는 그것을 풀 스레드가 없다: 자식에서 새로 만든다.
// fork 전에 잡아 두지는 않는다: 그 사이 할당기의 fork 처리가 먼저 잠겼으면 여기서 malloc 하는 스레드와 서로 기다린다
static void dgt_after_fork(void) { pthread_mutex_init(&g_dgt_lock, NULL); }

static char *(*dgt_real(void))(const char *, const char *) {
    static char *(*real)(const char *, const char *) = NULL;
    if (!real) real = (char *(*)(const char *, const char *))dlsym(RTLD_NEXT, "bindtextdomain");
    return real;
}

static char *dgt_named(const char *domain) {
    for (struct dgt_bound *b = g_dgt_bound; b; b = b->next) if (!strcmp(b->domain, domain)) return b->dir;
    return NULL;
}

// 준 이름을 적어 두고 그 사본을 준다. 자리가 없으면 NULL
static char *dgt_name(const char *domain, const char *dir) {
    struct dgt_bound **at = &g_dgt_bound, *b;
    while ((b = *at) && (strcmp(b->domain, domain) || strcmp(b->dir, dir))) at = &b->next;
    if (b) {
        *at = b->next;
    } else {
        size_t domain_size = strlen(domain) + 1, dir_size = strlen(dir) + 1;
        b = malloc(sizeof(*b) + domain_size + dir_size);
        if (!b) return NULL;
        memcpy(b->domain, domain, domain_size);
        b->dir = memcpy(b->domain + domain_size, dir, dir_size);
    }
    b->next = g_dgt_bound;
    g_dgt_bound = b;
    return b->dir;
}

static int dgt_has(const char *host, const char *lang, size_t len, const char *domain) {
    char path[PATH_MAX];
    if (snprintf(path, sizeof(path), "%s/%.*s/LC_MESSAGES/%s.mo", host, (int)len, lang, domain) >= (int)sizeof(path)) return 0;
    return syscall(__NR_faccessat, AT_FDCWD, path, R_OK) == 0;   // 진짜 경로라 훅의 syscall 을 다시 지나도 그대로다
}

// glibc 처럼 ko_KR.UTF-8 → ko_KR → ko 로 줄여 가며 본다
static int dgt_has_language(const char *host, const char *lang, size_t len, const char *domain) {
    if (dgt_has(host, lang, len, domain)) return 1;
    for (const char *cut = "@._"; *cut; cut++) {
        const char *at = memchr(lang, *cut, len);
        if (!at) continue;
        len = (size_t)(at - lang);
        if (len && dgt_has(host, lang, len, domain)) return 1;
    }
    return 0;
}

// 쓸 말들: LANGUAGE 의 차례대로, 그다음 로캘. 번역을 쓰지 않는 로캘(C)이면 빈 글
static const char *dgt_languages(char *buf, size_t size) {
    const char *locale = getenv("LC_ALL");
    if (!locale || !locale[0]) locale = getenv("LC_MESSAGES");
    if (!locale || !locale[0]) locale = getenv("LANG");
    if (!locale || !locale[0] || !strcmp(locale, "C") || !strcmp(locale, "POSIX") || !strncmp(locale, "C.", 2)) return "";
    const char *list = getenv("LANGUAGE");
    if (snprintf(buf, size, "%s:%s", list ? list : "", locale) >= (int)size) return "";
    return buf;
}

// domain 의 .mo 가 있는 폴더의 진짜 자리. 어디에도 없으면 준 폴더의 자리를 buf 에 두고 *found = 0
static const char *dgt_host(const char *domain, const char *dir, char *buf, char *pack, int *found) {
    char list[512];
    const char *host = rewrite_path(dir, buf, PATH_MAX);
    *found = 0;
    if (snprintf(pack, PATH_MAX, "%s" DGT_LANGPACK, g_ddnatv_root) >= PATH_MAX) return host;
    for (const char *at = dgt_languages(list, sizeof(list)); *at; ) {
        size_t len = strcspn(at, ":");
        if (len) {
            if (dgt_has_language(host, at, len, domain)) { *found = 1; return host; }
            if (dgt_has_language(pack, at, len, domain)) { *found = 1; return pack; }
        }
        at += len;
        if (*at) at++;
    }
    return host;
}

__attribute__((visibility("default"))) char *bindtextdomain(const char *domain, const char *dir) {
    char *(*real)(const char *, const char *) = dgt_real();
    if (!real) { errno = ENOSYS; return NULL; }
    init_ddnatv_hook();
    if (g_ddnatv_root[0] == '\0' || !domain || !domain[0]) return real(domain, dir);
    char *answer;
    pthread_mutex_lock(&g_dgt_lock);
    if (!dir) {
        answer = dgt_named(domain);
        if (!answer) answer = real(domain, NULL);
    } else {
        char host[PATH_MAX], pack[PATH_MAX];
        int found, saved = errno;
        // 상대 경로는 glibc 가 쓸 때의 작업 폴더로 푼다: 그 폴더는 이미 진짜 자리다
        const char *place = dir[0] == '/' ? dgt_host(domain, dir, host, pack, &found) : dir;
        errno = saved;
        answer = real(domain, place);
        if (answer) answer = dgt_name(domain, dir);
        if (!answer) errno = ENOMEM;
    }
    pthread_mutex_unlock(&g_dgt_lock);
    return answer;
}

__attribute__((visibility("default"))) char *textdomain(const char *domain) {
    static char *(*real)(const char *) = NULL;
    if (!real) real = (char *(*)(const char *))dlsym(RTLD_NEXT, "textdomain");
    if (!real) { errno = ENOSYS; return NULL; }
    if (domain && domain[0]) {
        pthread_mutex_lock(&g_dgt_lock);
        int named = dgt_named(domain) != NULL;
        pthread_mutex_unlock(&g_dgt_lock);
        if (!named) bindtextdomain(domain, DGT_DEFAULT);
    }
    return real(domain);
}

// glibc 자신의 글과 gettext 명령의 폴더. 번역이 없는 로캘이면 파일을 찾지 않는다 (모든 프로그램이 시작할 때 지난다)
__attribute__((constructor)) static void dgt_libc(void) {
    char host[PATH_MAX], pack[PATH_MAX];
    int found, saved = errno;
    init_ddnatv_hook();
    if (g_ddnatv_root[0] != '\0') {
        pthread_atfork(NULL, NULL, dgt_after_fork);
        setenv("TEXTDOMAINDIR", DGT_DEFAULT, 0);
        const char *place = dgt_host("libc", DGT_DEFAULT, host, pack, &found);
        if (found && dgt_real()) dgt_real()("libc", place);
    }
    errno = saved;
}
#endif
