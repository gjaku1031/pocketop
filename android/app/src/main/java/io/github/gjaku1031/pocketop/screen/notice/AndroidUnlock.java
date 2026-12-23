package io.github.gjaku1031.pocketop.screen.notice;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.admin.DevicePolicyManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager.Authenticators;
import android.hardware.biometrics.BiometricPrompt;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.shellinput.ShellInput;
import io.github.gjaku1031.pocketop.text.Texts;

/** 생체 확인 (결정 68): 지문·얼굴, 없거나 안 되면 화면 잠금의 PIN·패턴·비밀번호. 시스템이 그리는 창이라 앱이나 게스트가 흉내 내지 못한다 */
public final class AndroidUnlock implements Notices.Gate {
    private static final String TAG = "PocketopNotice";
    private final Activity act;
    private final UnlockSkip skip;
    private CancellationSignal showing;

    /**
     * 화면 하나의 생체 확인을 만든다.
     *
     * @param act  시스템 확인 창을 띄울 Activity
     * @param skip 개발판의 '생체 확인 건너뛰기'
     */
    public AndroidUnlock(Activity act, UnlockSkip skip) { this.act = act; this.skip = skip; }

    @Override public boolean skip() {
        if (skip.on()) Log.w(TAG, "생체 확인을 건너뜀 (개발판)");
        return skip.on();
    }

    @Override public boolean secure() { return act.getSystemService(KeyguardManager.class).isDeviceSecure(); }

    @Override public void unlock(PocketopRequest r, Runnable ok) {
        cancel();
        CancellationSignal mine = showing = new CancellationSignal();
        ShellInput.of(act).typing(this, true);   // 이 창에서 화면 잠금의 PIN 을 키보드로 칠 수 있다
        new BiometricPrompt.Builder(act)
                .setTitle(Texts.get(R.string.notice_unlock_title))
                .setSubtitle(r.title())
                .setDescription(r.body())   // 제목만으로는 같은 명령의 다른 인자(홈을 지키는지)를 가르지 못한다
                .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG | Authenticators.DEVICE_CREDENTIAL)
                .build()
                .authenticate(mine, act.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                        ended(mine);
                        if (!mine.isCanceled()) ok.run();
                    }
                    @Override public void onAuthenticationError(int code, CharSequence text) {
                        ended(mine);
                        Log.i(TAG, "생체 확인을 마치지 않음: " + code);
                    }
                });
    }

    /** 그 창이 끝났다. 이미 새 창이 떴으면 그 창의 것은 그대로 둔다 */
    private void ended(CancellationSignal which) {
        if (showing != which) return;
        showing = null;
        ShellInput.of(act).typing(this, false);
    }

    /** 떠 있는 확인 창을 닫는다 (요청이 끝났거나 화면이 닫힌다) */
    public void cancel() {
        CancellationSignal open = showing;
        if (open == null) return;
        open.cancel();
        ended(open);
    }

    /** 화면 잠금을 정하는 안드로이드 설정을 연다 */
    public void openLockSettings() {
        try {
            act.startActivity(new Intent(DevicePolicyManager.ACTION_SET_NEW_PASSWORD));
        } catch (ActivityNotFoundException e) {
            act.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
        }
    }
}
