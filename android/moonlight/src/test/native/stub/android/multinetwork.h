// 호스트 시험용: NDK 의 android/multinetwork.h 가운데 pocketop_network.c 가 쓰는 것만
#pragma once
#include <stdint.h>
typedef uint64_t net_handle_t;
#define NETWORK_UNSPECIFIED ((net_handle_t)0)
int android_setsocknetwork(net_handle_t network, int fd);
