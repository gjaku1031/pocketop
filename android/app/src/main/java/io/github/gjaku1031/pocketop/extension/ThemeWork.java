package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * 사람이 화면에서 고른 테마 하나의 처음과 끝 (규격 3.7): 물을 것이 있는지 알아보고, 있으면 묻게 하고, 입히거나 벗기고, 어떻게 됐는지 알린다.
 * 입히면 폰 화면이 새로 세워지므로 하는 중이라는 것은 화면이 아니라 여기가 쥔다. 프로세스에 하나이고 메인 스레드에서 쓴다.
 * 마켓의 "적용" 도 이것을 부른다. 안드로이드 없이 돈다 (단위 시험)
 */
public final class ThemeWork {
    /** 벗기는 일의 이름 ({@link #doing}, {@link #pick}) */
    public static final String NONE = "";

    private final Extensions extensions;
    private final Executor worker, main;
    private final Consumer<Extensions.Result> tell;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private String doing;

    /** @param tell 일의 끝을 사람에게 알린다. 메인 스레드에서 부른다 */
    public ThemeWork(Extensions extensions, Executor worker, Executor main, Consumer<Extensions.Result> tell) {
        this.extensions = extensions;
        this.worker = worker;
        this.main = main;
        this.tell = tell;
    }

    /** 입히는 중인 테마 ({@link Theme#key}), 벗기는 중이면 {@link #NONE}, 하는 일이 없으면 null */
    public String doing() { return doing; }

    /** 하는 일이 바뀌면 메인 스레드에서 부른다 */
    public void addObserver(Runnable r) { observers.add(r); }
    public void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 테마를 골랐다. 벗길 테마를 입힌 뒤에 바뀐 것이 없으면 바로 한다
     *
     * @param theme {@link Theme#key}, 벗기려면 {@link #NONE}
     * @param ask   바뀐 것이 있다: 어떻게 할지 묻고 답을 {@link #go} 로. 답이 없으면 아무 일도 없다
     */
    public void pick(String theme, Consumer<List<String>> ask) {
        run(theme, () -> {
            List<String> changed;
            try {
                changed = extensions.planTheme();
            } catch (IOException | InterruptedException e) {
                Log.w(Extensions.TAG, "입은 테마를 살피지 못함", e);
                return new End(new Extensions.Result(false, Texts.get(theme.equals(NONE) ? R.string.theme_off_failed : R.string.theme_failed, FailureText.text(e)), List.of()), null);
            }
            return changed.isEmpty() ? new End(change(theme, false), null) : new End(null, changed);
        }, ask);
    }

    /** @param keep 입힌 뒤에 바뀐 것은 지금 그대로 둔다 */
    public void go(String theme, boolean keep) { run(theme, () -> new End(change(theme, keep), null), changed -> { }); }

    private Extensions.Result change(String theme, boolean keep) { return theme.equals(NONE) ? extensions.undress(keep) : extensions.wear(theme, keep); }

    /** 끝이거나 물을 것이거나 */
    private record End(Extensions.Result result, List<String> changed) { }
    private interface Step { End run(); }

    private void run(String theme, Step step, Consumer<List<String>> ask) {
        if (doing != null) return;   // 하는 동안 또 누른 것
        set(theme);
        worker.execute(() -> {
            End end = step.run();
            main.execute(() -> {
                set(null);
                if (end.changed == null) tell.accept(end.result); else ask.accept(end.changed);
            });
        });
    }

    private void set(String what) {
        doing = what;
        for (Runnable r : observers) r.run();
    }
}
