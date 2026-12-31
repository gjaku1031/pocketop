package io.github.gjaku1031.pocketop.clip;

import android.content.ClipData;
import android.content.Context;

import io.github.gjaku1031.pocketop.gui.GuiClient;

/** 폰의 클립보드에서 글이 아닌 것을 맡는다. 지금 판은 글만 잇는다: 게스트의 다리(pocketop-clip-bridge)가 글만 안다. avf 판의 짝은 {@code src/avf} 에 있다 */
final class ClipImages {
    ClipImages(Context ctx, GuiClient gui, ClipRelay relay) { }

    void start() { }

    void stop() { }

    /** 폰의 클립보드를 글로 읽기 전에 본다 */
    Seen see(ClipData c) { return Seen.TEXT; }

    enum Seen {
        /** 글로 읽는다 */
        TEXT,
        /** 글이 아니고, 이미 본 것이거나 넘기지 않는 것이다 */
        KNOWN,
        /** 글이 아니고, 새로 복사한 것이다 */
        FRESH
    }
}
