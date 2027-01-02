/* SPDX-License-Identifier: MIT */
/*
 * 패치 0004 의 시험 (U-54): RADV 가 Xclipse 에서 압축된(DCC) 그림에 AMD 화면 장치의 한도 2560 을 답하지 않는지.
 * 그 한도를 답하면 게스트의 zink 은 더 큰 그림을 만들고도 다시 들이지 못한다 (docs/FINDINGS.md F-215).
 * 드라이버를 짓고 난 build.sh 가 이 기계의 컴파일러로 지어 돌린다. 패치가 없으면 실패한다. 그림의 바이트는 여기서 보지 못한다: gpu-probe modifier.
 */
#include <stdio.h>

#include "ac_surface.c"

static int check(const char *what, enum amd_gfx_level level, int xclipse, uint64_t modifier, uint32_t want)
{
	struct radeon_info info = { .gfx_level = level, .xclipse_model = xclipse };
	uint32_t w = 0, h = 0;

	ac_modifier_max_extent(&info, modifier, &w, &h);
	printf("%s: 0x%llx 한도 %ux%u, 바라는 것 %u\n", what, (unsigned long long)modifier, w, h, want);
	return w != want || h != want;
}

int main(void)
{
	/* S26 에서 RADV 가 알리는 것 가운데 상류가 2560 으로 묶는 둘 */
	static const uint64_t dcc[] = { 0x20000001876bb03, 0x200000018767b03 };
	int bad = 0;

	for (unsigned i = 0; i < sizeof(dcc) / sizeof(*dcc); i++) {
		bad += check("Xclipse", GFX10_3, AC_XCLIPSE_960, dcc[i], 16384);
		bad += check("AMD", GFX10_3, AC_XCLIPSE_NONE, dcc[i], 2560); /* 다른 GPU 의 답은 그대로 */
	}
	return bad != 0;
}
