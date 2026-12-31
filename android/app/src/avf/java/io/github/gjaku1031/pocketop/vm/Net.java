package io.github.gjaku1031.pocketop.vm;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

/** 폰이 지금 쓰는 네트워크. 우분투가 받는 것도 이리로 간다 */
public enum Net {
    /** 없다. 우분투가 스스로 기다린다 */
    NONE,
    /** 마음껏 쓴다 */
    FREE,
    /** 쓰는 만큼 돈이나 한도가 든다: 까는 동안에는 허락 없이 받지 않는다 */
    METERED;

    /**
     * 지금의 네트워크. {@code isActiveNetworkMetered} 를 쓰지 않는다: 네트워크가 아예 없을 때도 true 라 끊긴 것을 모바일 데이터로 안다.
     *
     * @param c 아무 Context
     * @return 지금의 것
     */
    public static Net now(Context c) {
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = m.getNetworkCapabilities(m.getActiveNetwork());
        return n == null ? NONE : n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ? FREE : METERED;
    }
}
