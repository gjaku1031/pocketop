package io.github.gjaku1031.pocketop;

import android.util.Log;

import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;

/**
 * 문라이트 모니터 앱의 adapter ({@link MonitorApps}): 오면 마지막 스트림 PC 에 붙고, 떠나면 연결만 끊는다 (#15 정한 것 7).
 * 키는 스트림 PC 로, 진짜 뗌이 오지 않을 때는 PC 에 눌러 둔 키·버튼을 뗀다 (#85·#352). 세션에 하나 (스트림이 세션 것이다)
 */
final class MoonlightApp implements MonitorApps.Adapter {
    /** 세션의 스트림 (처음 부를 때 만든다) */
    private final java.util.function.Supplier<MoonlightStream> stream;
    /** 만들어 둔 스트림만 (없으면 null, 여기서 만들지 않는다) */
    private final java.util.function.Supplier<MoonlightStream> made;

    /** 게임 스트리밍이 켜졌나 ({@code extension.AppFeatures}) */
    private final java.util.function.BooleanSupplier on;

    MoonlightApp(java.util.function.BooleanSupplier on, java.util.function.Supplier<MoonlightStream> stream, java.util.function.Supplier<MoonlightStream> made) {
        this.on = on;
        this.stream = stream;
        this.made = made;
    }

    /** 이미 문라이트일 때 또 골라도 알린다: 연결이 끊긴 뒤 타일을 다시 누르면 다시 붙어야 한다 (붙어 있으면 아무 일도 없다) */
    @Override public void enter() { stream.get().enter(); }

    @Override public void leave() { stream.get().leave(); }

    @Override public boolean key(KeyRoute.Kind kind, MonitorApps.Key k) {
        switch (kind) {
            case STREAM: {
                // 누름·뗌만 (ACTION_MULTIPLE 은 화면 키보드의 글자 묶음이라 PC 키가 아니다). 반복·끼인 키는 StreamInput 이 거른다
                if (!k.down() && !k.up()) return true;
                MoonlightStream s = stream.get();
                s.input().key(k.code(), k.scan(), k.device(), k.down(), k.repeat(), k.modifiers());
                // 키 지연 재기 (#325): 켰을 때만, 누름의 시각만 (키 값은 적지 않는다)
                io.github.gjaku1031.pocketop.moonlight.KeyTiming kt = s.keyTiming();
                if (k.down() && k.repeat() == 0 && kt.on()) kt.down(k.eventTime(), k.rxNanos(), System.nanoTime(), System.currentTimeMillis());
                return true;
            }
            case STREAM_HANGUL:
                stream.get().input().hangulKey();
                Log.i(PocketopActivity.TAG, "문라이트 Ctrl+Space → PC 에 한/영 키");
                return true;
            default:
                return false;
        }
    }

    /** PC 로는 글자가 그대로 가므로 데스크탑의 배열과 상관없다 ({@code Shortcut}) */
    @Override public boolean strike(io.github.gjaku1031.pocketop.favourite.Shortcut s, io.github.gjaku1031.pocketop.input.KeyboardLayout layout) {
        return stream.get().input().strike(s.scans(io.github.gjaku1031.pocketop.input.KeyboardLayout.US));
    }

    @Override public io.github.gjaku1031.pocketop.moonlight.StreamInput stream() { return stream.get().input(); }

    @Override public boolean usable() { return on.getAsBoolean(); }

    /** 붙을 PC 가 없으면 전환이 'PC 없음' 글로 데려갈 뿐이라 건너뛴다 */
    @Override public boolean switchable() { return usable() && stream.get().selected() != null; }

    /** 스트림 PC 에 눌러 둔 키·버튼을 뗀다. 스트림을 만든 적이 없으면 아무 일도 없다 (여기서 만들지 않는다) */
    @Override public void releaseInput() {
        MoonlightStream s = made.get();
        if (s != null) s.input().releaseAll();
    }

    @Override public void coverModifiers() {
        MoonlightStream s = made.get();
        if (s != null) s.input().coverModifiers();
    }
}
