package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.door.DoorKey;
import io.github.gjaku1031.pocketop.door.DoorKeys;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 상주에게 문 서명의 공개 키를 내주는 곳 (ADR-0074). 상주(셸 uid)가 {@code content call --uri content://<패키지>.door --method key} 로 부른다.
 * binder 가 답이 이 패키지의 프로세스에서 왔음을 보장한다: 상주를 띄운 셸 명령을 고쳐도 가짜 공개 키를 심지 못한다.
 * <p>
 * <b>공개 키 말고는 아무것도 답하지 않는다.</b> 다른 method·query·insert·update·delete·getType·파일 열기는 모두 거절하거나 비어 있다 ({@link #answer}).
 * 부르는 쪽을 가리지 않는다: 공개 키는 비밀이 아니고, 이 답으로 할 수 있는 일은 서명을 확인하는 것뿐이다. 그래서 exported 이고 권한이 없다.
 */
@NotShown("로그")
public final class DoorKeyProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    /**
     * 답할 것을 고른다 (시험). {@link DoorKeys#METHOD} 하나만 받는다.
     *
     * @param method 부른 method
     * @param arg    인자 (받지 않는다: 있으면 거절)
     * @return 받으면 true
     */
    static boolean answers(String method, String arg) { return DoorKeys.METHOD.equals(method) && arg == null; }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (!answers(method, arg) || extras != null && !extras.isEmpty()) return null;
        return answer();
    }

    /** @return 공개 키 하나만 든 Bundle, 키를 못 쓰면 null */
    private static Bundle answer() {
        try {
            Bundle b = new Bundle();
            b.putString(DoorKeys.RESULT, DoorKeys.encode(DoorKey.publicKey()));
            return b;
        } catch (java.security.GeneralSecurityException | java.io.IOException | RuntimeException e) {
            Log.w(DoorKey.TAG, "공개 키를 내주지 못함", e);
            return null;
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
