package io.github.gjaku1031.pocketop.phonefiles;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;

/**
 * 명령이 받은 경로가 폰 저장소 안일 때 여는 법. '우분투에서 폰 파일 쓰기' 가 꺼져 있으면 명령도 폰의 파일을 읽거나 쓰지 않는다.
 * 앱이 내보낸 다운로드/Pocketop 의 것만 예외다: 권한 없이도 앱의 것이라, 내보낸 백업을 그 경로로 가져오던 길이 그대로 된다.
 */
public final class PhoneStorage {
    /** 폰의 사용자 폴더 (안드로이드의 경로) */
    public static final String SHARED = "/storage/emulated/0";
    /** 앱이 내보내는 폴더 (폰 저장소 안의 자리) */
    static final String OURS = "Download/Pocketop/";

    private PhoneStorage() { }

    /**
     * 읽을 주소를 찾는다.
     *
     * @param c 아무 Context
     * @param f 폰의 진짜 경로 ({@code command.GuestPath#hostFile})
     * @return 열 수 있는 주소, 파일이 없으면 null
     * @throws ShownFailure 폰 저장소인데 폰 파일 쓰기가 꺼져 있다
     */
    public static Uri readable(Context c, File f) throws ShownFailure {
        String at = within(SHARED, f);
        if (at == null || PhoneFiles.on(c)) return f.isFile() ? Uri.fromFile(f) : null;
        if (!at.startsWith(OURS)) throw new ShownFailure(Texts.get(R.string.phone_files_needed));
        return ours(c, at);
    }

    /**
     * 쓰기 전에 본다.
     *
     * @param c 아무 Context
     * @param f 폰의 진짜 경로
     * @throws ShownFailure 폰 저장소인데 폰 파일 쓰기가 꺼져 있다
     */
    public static void checkWrite(Context c, File f) throws ShownFailure {
        if (within(SHARED, f) != null && !PhoneFiles.on(c)) throw new ShownFailure(Texts.get(R.string.phone_files_needed));
    }

    /**
     * 폰 저장소 안의 자리. 우분투 안의 링크로 폰을 가리킨 것도 알아본다.
     *
     * @param phone 폰 저장소의 경로
     * @param f     볼 파일
     * @return 폰 저장소 안의 상대 경로, 밖이면 null
     */
    static String within(String phone, File f) {
        String real;
        try {
            real = f.getCanonicalPath();
        } catch (IOException e) {
            real = f.getAbsolutePath();
        }
        for (String p : new String[]{f.getAbsolutePath(), real}) {
            if (p.equals(phone)) return "";
            if (p.startsWith(phone + "/")) return p.substring(phone.length() + 1);
        }
        return null;
    }

    /** 앱이 만든 파일을 MediaStore 에서. 경로로 열면 권한이 없는 앱은 제 파일도 열지 못한다 (F-180) */
    private static Uri ours(Context c, String at) {
        int cut = at.lastIndexOf('/') + 1;
        String where = MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.OWNER_PACKAGE_NAME + "=?";
        try (Cursor cur = c.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, new String[]{MediaStore.MediaColumns._ID}, where,
                new String[]{at.substring(0, cut), at.substring(cut), c.getPackageName()}, null)) {
            return cur == null || !cur.moveToFirst() ? null : ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cur.getLong(0));
        }
    }
}
