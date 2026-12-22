package io.github.gjaku1031.pocketop.door;

import android.annotation.SuppressLint;
import android.os.IBinder;

/** 셸 uid 의 상주가 시스템 서비스를 숨은 API 로 얻는 길. app_process 로 바로 띄운 프로세스에는 숨은 API 제한이 걸리지 않는다 (제한은 zygote 가 앱에 건다) */
public final class SystemBinder {
    private SystemBinder() { }

    /**
     * 서비스의 바인더를 얻는다. 아직 뜨지 않은 서비스면 안드로이드가 잠깐 기다린다.
     *
     * @param name 서비스 이름 (예: clipboard)
     * @return 바인더, 그런 서비스가 없으면 null
     * @throws ReflectiveOperationException 이 안드로이드에 그 메서드가 없다
     */
    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})   // 셸 uid 의 app_process 에서만 돈다 (위)
    public static IBinder get(String name) throws ReflectiveOperationException {
        return (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
    }
}
