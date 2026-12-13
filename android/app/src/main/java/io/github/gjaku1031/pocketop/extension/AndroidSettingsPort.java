package io.github.gjaku1031.pocketop.extension;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.File;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** {@link ExtensionSettings} 의 폰 쪽 */
public final class AndroidSettingsPort implements ExtensionSettings.Port {
    private static final String PENDING = "pendingApply";

    private final SharedPreferences prefs;
    private final Services services;
    private final Actions actions;

    private AndroidSettingsPort(Context app, Services services, Actions actions) {
        prefs = app.getSharedPreferences("deck-extensions", Context.MODE_PRIVATE);
        this.services = services;
        this.actions = actions;
    }

    /** @param failed 값은 저장됐지만 apply 가 안 됐다 (아무 스레드에서) */
    public static ExtensionSettings settings(Context app, Declared declared, Services services, Actions actions, Consumer<ExtensionSetting> failed) {
        return new ExtensionSettings(declared, new SettingStore(new File(LinuxRuntime.hostHome())), new AndroidSettingsPort(app, services, actions), failed);
    }

    @Override public boolean ready(String ext) { return services.ready(ext); }
    @Override public void apply(ExtensionRun run, String value, IntConsumer ended) { actions.apply(run, value, ended); }
    @Override public Set<String> pending() { return new TreeSet<>(prefs.getStringSet(PENDING, Set.of())); }
    @Override public void pending(Set<String> keys) { prefs.edit().putStringSet(PENDING, keys).apply(); }
}
