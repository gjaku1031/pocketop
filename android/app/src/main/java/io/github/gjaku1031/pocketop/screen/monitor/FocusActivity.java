package io.github.gjaku1031.pocketop.screen.monitor;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.Display;

/**
 * 모니터로 간 포커스를 폰으로 가져올 때 부르는 이름 (F-200, UPSTREAM.md U-65). 이 화면은 뜨지 않는다.
 * <p>
 * 우리 화면이 하나 닫힐 때마다 안드로이드는 모니터의 가려진 홈을 깨우고, 그러면 키가 모니터로 간다. 우리 태스크는 여전히 맨 앞으로 알려져 있어
 * 태스크를 앞으로 부르거나 맨 위 화면을 다시 불러도 포커스가 오지 않는다. 같은 태스크에 들 다른 화면을 아래의 두 플래그로 부르면 안드로이드는
 * 홈 화면에서 아이콘을 누른 것처럼 다룬다: 새 화면을 만들거나 닫지 않고 태스크와 그 디스플레이만 맨 앞으로 올린다.
 */
public final class FocusActivity extends Activity {
    /**
     * 포커스를 폰으로 가져온다. 이미 맨 앞으로 알려진 태스크에만 쓴다.
     *
     * @param from 폰의 앞에 있는 우리 화면
     * @return 불렀으면 true. 안드로이드가 거절했으면 false
     */
    public static boolean bring(Activity from) {
        try {
            from.startActivity(new Intent(from, FocusActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
                    ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle());
            return true;
        } catch (RuntimeException e) {
            Log.w("Pocketop", "포커스를 가져오지 못함", e);
            return false;
        }
    }

    /**
     * 태스크가 그새 없어졌으면 정말로 뜬다: 폰을 가리지 않게 바로 닫는다. 태스크의 뿌리로 떴으면 사람이 최근 앱에서 Pocketop 을 연 것이다:
     * 안드로이드는 아이콘으로 열지 않은 태스크에 {@link #bring} 이 준 인텐트를 대표로 적어 둘 수 있고, 앱이 죽은 뒤에는 그것부터 연다
     */
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (isTaskRoot()) startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(this, "io.github.gjaku1031.pocketop.PocketopActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
