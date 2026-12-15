package io.github.gjaku1031.pocketop.extension;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.gjaku1031.pocketop.PocketopApp;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.function.Consumer;

/** {@link Asks} 의 폰 쪽 */
public final class AndroidAskPort implements Asks.Port {
    private final Context app;
    private final Consumer<String> toast, blocked;
    private final ExtensionSettings settings;

    /**
     * @param toast   폰 머리줄의 잠깐 알림
     * @param blocked 이 확장의 요청을 받지 않기로 저장한다
     */
    public AndroidAskPort(Context app, ExtensionSettings settings, Consumer<String> toast, Consumer<String> blocked) {
        this.app = app.getApplicationContext();
        this.settings = settings;
        this.toast = toast;
        this.blocked = blocked;
    }

    @Override public String name(String id) { return Installed.name(LinuxRuntime.root(), new File(LinuxRuntime.hostHome()), id, Texts.locale().getLanguage()); }
    @Override public boolean on() { return PocketopSettings.extensionAsks(app); }
    @Override public boolean blocked(String id) { return PocketopSettings.extensionsBlocked(app).contains(id); }
    @Override public void block(String id) { blocked.accept(id); }
    @Override public Set<String> muted() { return PocketopSettings.extensionsMuted(app); }
    @Override public MutedTargets mutedTargets() { return PocketopSettings.mutedTargets(app); }
    @Override public void muteTarget(String ext, String target, boolean off) { ((PocketopApp) app).muteTarget(ext, target, off); }
    @Override public void alert(ExtensionAlerts.Alert a) { ((PocketopApp) app).sideAlerts().add(a, System.currentTimeMillis()); }
    @Override public void clear(String ext, String tag) { ((PocketopApp) app).sideAlerts().clear(ext, tag); }
    @Override public void toast(String text) { toast.accept(text); }

    @Override public String setting(String ext, String id) { return settings.get(ext, id); }
    @Override public boolean set(String ext, String id, String value) throws IOException { return settings.set(ext, id, value); }

    @Override public boolean share(String title, String text) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
        if (!title.isEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, title);
        try {
            app.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (RuntimeException e) {   // 받을 앱이 없거나 시스템이 막았다. 어떤 예외인지는 안드로이드의 판마다 다르고, 부탁 하나 때문에 앱이 죽으면 안 된다
            Log.w("PocketopExtension", "공유 시트를 열지 못함", e);
            return false;
        }
    }
}
