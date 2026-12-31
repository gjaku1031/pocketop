// Pocketop: 여기부터 malloc·calloc·strdup·free 는 부름마다의 자리를 쓴다 (signal-room.c, docs/UPSTREAM.md U-29). 끝은 signal-room-off.c
#undef strdup // 옛 glibc 는 매크로로 준다
#define malloc psl_room_malloc
#define calloc psl_room_calloc
#define strdup psl_room_strdup
#define free psl_room_free
