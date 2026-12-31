package io.github.gjaku1031.pocketop.guest;

import android.content.Context;

import java.util.function.Function;

/** 이 프로세스에 꽂힌 것: 이 판의 {@link Guest} 와 {@link UbuntuSetup}. 꽂기 전에는 우분투가 없는 것으로 답한다 */
final class GuestParts {
    static volatile Guest guest = new NoGuest();
    static volatile Function<Context, UbuntuSetup> setup;

    private static UbuntuSetup none;

    private GuestParts() { }

    static UbuntuSetup setup(Context c) {
        Function<Context, UbuntuSetup> f = setup;
        return f == null ? none() : f.apply(c);
    }

    private static synchronized UbuntuSetup none() {
        if (none == null) none = new NoSetup();
        return none;
    }
}
