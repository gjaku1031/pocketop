package io.github.gjaku1031.pocketop.door;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 문 좁히기가 기대는 것을 시작할 때 한 번 본다 (ADR-0074): release 빌드의 앱 프로세스는 dumpable 이 아니라 같은 uid 의 게스트가
 * {@code /proc/<앱 pid>/mem} 을 읽거나 ptrace 로 붙지 못한다. dumpable 이 아니면 커널이 {@code /proc/self} 의 파일을 root 것으로 보인다:
 * 그것으로 가른다. debuggable 빌드는 dumpable 이라 문 좁히기가 무력하다 (그렇게 적고 넘어간다).
 */
@NotShown("로그")
public final class DumpableCheck {
    private static final String TAG = DoorKey.TAG;

    private DumpableCheck() { }

    /**
     * @param memOwner   {@code /proc/self/mem} 의 주인 uid (못 읽었으면 -1)
     * @param myUid      이 프로세스의 uid
     * @param debuggable debuggable 빌드
     * @return 로그 한 줄과 수준: 기대가 깨졌으면 "경고:" 로 시작한다
     */
    static String line(int memOwner, int myUid, boolean debuggable) {
        if (memOwner < 0) return "문 좁히기: 앱 프로세스의 dumpable 을 확인하지 못함";
        boolean dumpable = memOwner == myUid;
        if (!dumpable) return "문 좁히기: 앱 프로세스는 dumpable 이 아님 (같은 uid 가 메모리를 읽지 못한다)";
        return debuggable ? "문 좁히기: debuggable 빌드라 앱 프로세스가 dumpable — 같은 uid(게스트)가 앱 메모리를 읽을 수 있어 문 좁히기가 무력하다 (ADR-0074)"
                : "경고: 문 좁히기: release 빌드인데 앱 프로세스가 dumpable — 같은 uid(게스트)가 앱 메모리를 읽을 수 있다 (ADR-0074 의 기대가 깨짐)";
    }

    /**
     * 앱 프로세스가 dumpable 인지 로그에 한 줄 남긴다. 시작할 때 한 번 (메인 프로세스, 아무 스레드, {@code PocketopApp} 이 부른다).
     *
     * @param c debuggable 빌드인지 읽을 컨텍스트
     */
    public static void log(Context c) {
        int owner;
        try {
            owner = Os.stat("/proc/self/mem").st_uid;
        } catch (ErrnoException e) {
            owner = -1;
        }
        String line = line(owner, android.os.Process.myUid(), (c.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        if (line.startsWith("경고:")) Log.w(TAG, line); else Log.i(TAG, line);
    }
}
