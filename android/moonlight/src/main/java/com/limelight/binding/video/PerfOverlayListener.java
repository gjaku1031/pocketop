// Pocketop 이 고친 파일 (modified for Pocketop, 2026-12). 고친 곳은 "Pocketop:" 주석, 목록은 android/moonlight/UPSTREAM.md
// 원본: Artemis (https://github.com/ClassicOldSong/moonlight-android), GPL-3.0
package com.limelight.binding.video;

public interface PerfOverlayListener {
    // Pocketop: 상류는 다 만든 글(String)을 준다. 디코더의 입력 스레드에서 불리므로 수만 준다 (F-33)
    void onPerfUpdate(final PocketopPerf perf);
}
