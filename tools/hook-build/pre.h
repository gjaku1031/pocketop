#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#define openat2 __pocketop_glibc_openat2
#include <fcntl.h>
#undef openat2
