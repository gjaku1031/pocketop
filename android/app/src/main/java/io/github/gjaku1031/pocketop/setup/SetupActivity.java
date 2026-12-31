package io.github.gjaku1031.pocketop.setup;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.screen.guide.GuideViews;
import io.github.gjaku1031.pocketop.screen.guide.PermissionRows;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Theme;


/**
 * 권한 화면 (알림·배터리 최적화 제외·앱 설치·카메라와 마이크). 폰 화면에만 뜬다. 설치 가이드를 마친 뒤(또는 이미 쓰던 사람) 권한이 하나라도
 * 빠져 있으면 PocketopActivity 가 켤 때 띄우고, 설정에서도 연다. 처음 까는 사람은 설치 가이드의 권한 단계에서 같은 줄을 본다 ({@link PermissionRows})
 */
public class SetupActivity extends io.github.gjaku1031.pocketop.screen.PhoneActivity {
    /**
     * 이 화면을 여는 Intent.
     *
     * @param c 여는 쪽 Context ({@code PocketopActivity}·설정)
     * @return startActivity 에 넘길 Intent
     */
    public static Intent intent(Context c) { return new Intent(c, SetupActivity.class); }

    /**
     * 켤 때 이 화면을 스스로 띄울지: 권한이 하나라도 빠졌을 때만. 카메라·마이크는 한 번 거절했으면 빠진 것으로 치지 않는다
     * (사용자 12-06: 게스트가 장치를 열 때만 다시 묻고 머리줄로 알린다)
     *
     * @param c 아무 Context
     * @return 빠진 권한이 있어 띄워야 하면 true
     */
    public static boolean shouldOpenOnStart(Context c) {
        return missing(PermissionRows.notificationsOn(c), PermissionRows.batteryExempt(c), c.getPackageManager().canRequestPackageInstalls(),
                PermissionRows.mediaGranted(c) || MediaPermission.declined(c));
    }

    /** 알림 · 배터리 최적화 제외 · 앱 설치 · 카메라·마이크 중 하나라도 없으면 true */
    static boolean missing(boolean notifications, boolean battery, boolean install, boolean media) {
        return !(notifications && battery && install && media);
    }

    private GuideViews.Page page;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        page = GuideViews.page(this);
        page.title().setText(Texts.get(R.string.setup_title));
        page.buttons().addView(new GuideViews(this).pill(Texts.get(R.string.setup_close), Theme.BLUE, Theme.CRUST, this::finish));
    }

    @Override protected void onResume() {
        super.onResume();
        // 안드로이드 설정에 다녀오면 권한 상태가 바뀌어 있다
        page.body().removeAllViews();
        page.body().addView(new GuideViews(this).para(Texts.get(R.string.setup_intro)));
        new PermissionRows(this).addTo(page.body(), null);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == MediaPermission.REQUEST) MediaPermission.answered(this);
        // 다시 그리기는 onResume (권한 창이 닫히면 불린다)
    }
}
