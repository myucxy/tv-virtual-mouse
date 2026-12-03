package io.github.livingroomcontrols;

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
import java.util.ArrayList;

public final class ReleaseApkProvider extends ContentProvider {
    static final String APK_TYPE = "application/vnd.android.package-archive";

    static Uri uri(Context context) {
        return Uri.parse("content://" + context.getPackageName() + ".updates/apk");
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) { return releaseFile(uri) == null ? null : APK_TYPE; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File apk = releaseFile(uri);
        if (apk == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File apk = releaseFile(uri);
        if (apk == null) throw new IllegalArgumentException("Unknown update URI");
        if (projection == null) projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        var columns = new ArrayList<String>();
        var values = new ArrayList<>();
        for (String column : projection) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) {
                columns.add(column);
                values.add(apk.getName());
            } else if (OpenableColumns.SIZE.equals(column)) {
                columns.add(column);
                values.add(apk.length());
            }
        }
        var cursor = new MatrixCursor(columns.toArray(String[]::new), 1);
        if (apk.isFile()) cursor.addRow(values);
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }

    private File releaseFile(Uri requested) {
        var context = getContext();
        return uri(context).equals(requested) ? ReleaseUpdates.apkFile(context) : null;
    }
}
