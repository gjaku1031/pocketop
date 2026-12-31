package io.github.gjaku1031.pocketop.clip;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.regex.Pattern;

/**
 * 데스크탑에서 복사한 그림을 붙이는 앱에 내준다. 밖에 열려 있지 않다({@code exported=false}): 클립보드에 넣은 주소만, 붙이는 앱에게만
 * 안드로이드가 읽게 해 준다. 읽기만 된다
 */
public final class ClipImageProvider extends ContentProvider {
    /** {@code gui.DesktopClip} 이 짓는 이름. 폴더 밖이나 폰의 그림을 가리키지 못하게 이 꼴만 받는다 */
    private static final Pattern NAME = Pattern.compile("desktop-[0-9-]+\\.(png|jpg)");

    private static String authority(Context c) { return c.getPackageName() + ".clip"; }

    static Uri uri(Context c, File image) { return new Uri.Builder().scheme("content").authority(authority(c)).appendPath(image.getName()).build(); }

    /** 우리가 넣은 그림인가 */
    static boolean ours(Context c, Uri uri) { return authority(c).equals(uri.getAuthority()); }

    private File file(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || uri.getPathSegments().size() != 1 || !NAME.matcher(name).matches()) throw new FileNotFoundException("no such image");
        return new File(new File(getContext().getCacheDir(), ClipImages.FOLDER), name);
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) { return String.valueOf(uri.getLastPathSegment()).endsWith(".jpg") ? "image/jpeg" : "image/png"; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("read only");
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        File f;
        try {
            f = file(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        MatrixCursor c = new MatrixCursor(new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, 1);
        c.addRow(new Object[] {f.getName(), f.length()});
        return c;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }

    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }

    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
}
