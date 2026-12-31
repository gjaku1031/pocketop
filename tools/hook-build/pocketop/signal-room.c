// Pocketop: 상류에 없는 Pocketop 의 고침. 시그널 처리기에서 execve 를 부르는 프로그램이 malloc 에 걸려 멎거나 죽지 않게 한다.
// 목록: docs/UPSTREAM.md U-29 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-signal-room.patch 가 부르는 줄을 단다. 시험은 test/exec-signal-test.sh.
//
// 까닭: execve·execv·execl·execle 은 시그널 처리기에서 불러도 되는 함수다 (POSIX 의 async-signal-safe). 죽는 프로그램이 보고 프로그램을
// 띄우는 것이 그 꼴이다. 훅은 새 프로그램의 인자와 환경을 malloc 으로 만들었다. 처리기가 malloc 도중에 끼어들었으면 그 자물쇠를 영영
// 기다리거나(스레드가 있을 때) 반쯤 고친 힙을 또 고쳐 죽는다.
//
// 하는 일: 상류의 env.c, exec_probe.c, static_programs.c, go_programs.c 와 exec.c 의 system() 앞까지에서 malloc·calloc·strdup·free 는 부름 하나가
// 쓰는 자리를 쓴다. ddnatv-hook.c 가 그 파일마다 앞에서 signal-room-on.c, 뒤에서 signal-room-off.c 를 넣는다. 사이에 있는 다른 파일(gettext.c,
// pidfd.c)은 받은 것을 오래 쥐므로 libc 의 malloc 이어야 한다.
// 자리는 훅의 execve()·posix_spawn() 과 fork() 의 예행연습이 제 스택에 열고 돌아갈 때 닫는다. 넘치면 커널에서 바로 받는다(mmap).
// - 처리기가 끼어들어 또 execve 를 불러도 제 자리를 따로 연다. 앞의 것은 건드리지 않는다.
// - vfork 한 자식은 부모와 메모리를 나눠 쓴다. 자리가 자식의 스택에 있어 exec 뒤 부모에 남는 것이 없다(넘쳐서 받은 것만 남는다).
//   그때 t_psl_room 도 닫히지 않은 채 남지만, 읽는 것은 자리를 연 부름 안에서뿐이고 거기서는 늘 새로 적은 뒤다.
// 그래서 그 파일들에서 자리를 쓰는 함수를 다른 데서 부르면 안 된다: 새 부르는 쪽이 생기면 거기서도 자리를 연다.

// 환경 변수가 60개쯤일 때까지 부름 하나가 쓰는 것은 1.1~2.6 KB 다 (12-31, 서버에서 잼). 처리기의 스택이 작을 수 있으니 크게 잡지 않는다
#define PSL_ROOM 4096

struct psl_big { // 자리에 안 들어가 따로 받은 것의 머리. 뒤에 내용이 온다
    struct psl_big *next;
    size_t size;
} __attribute__((aligned(16)));

struct psl_room {
    struct psl_big *big;
    size_t used;
    char first[PSL_ROOM] __attribute__((aligned(16)));
};

static __thread struct psl_room *t_psl_room;

// 돌려주는 것은 앞의 자리: psl_room_close 에 준다
static struct psl_room *psl_room_open(struct psl_room *room) {
    struct psl_room *outer = t_psl_room;
    room->big = NULL;
    room->used = 0;
    t_psl_room = room;
    return outer;
}

static void psl_room_close(struct psl_room *outer) {
    for (struct psl_big *b = t_psl_room->big; b;) {
        struct psl_big *next = b->next;
        psl_pages_free(b, b->size);
        b = next;
    }
    t_psl_room = outer;
}

static void *psl_room_malloc(size_t n) {
    struct psl_room *room = t_psl_room;
    if (n > SIZE_MAX / 2) {
        errno = ENOMEM;
        return NULL;
    }
    n = (n + 15) & ~(size_t)15;
    if (n <= sizeof(room->first) - room->used) {
        void *p = room->first + room->used;
        room->used += n;
        return p;
    }
    struct psl_big *b = psl_pages(sizeof(*b) + n);
    if (!b) return NULL;
    b->size = sizeof(*b) + n;
    b->next = room->big;
    room->big = b;
    return b + 1;
}

static void *psl_room_calloc(size_t count, size_t size) {
    size_t n;
    if (__builtin_mul_overflow(count, size, &n)) {
        errno = ENOMEM;
        return NULL;
    }
    void *p = psl_room_malloc(n);
    return p ? memset(p, 0, n) : NULL;
}

static char *psl_room_strdup(const char *s) {
    size_t n = strlen(s) + 1;
    char *p = psl_room_malloc(n);
    return p ? memcpy(p, s, n) : NULL;
}

// 스택의 자리는 닫을 때 함께 없어진다. 따로 받은 것은 바로 돌려준다: 정적 프로그램의 코드는 수백 MB 일 수 있다
static void psl_room_free(void *p) {
    if (!p) return;
    for (struct psl_big **at = &t_psl_room->big; *at; at = &(*at)->next) {
        struct psl_big *b = *at;
        if (b + 1 != p) continue;
        *at = b->next;
        psl_pages_free(b, b->size);
        return;
    }
}
