package com.fittee.app;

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

public final class AppFiles extends ContentProvider {
    static final String PHOTO = "photo";
    static final String UPDATE = "update";
    static final String BACKUP = "backup-share";

    static Uri uri(Context context, String kind, String name) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".files")
                .appendPath(kind).appendPath(name).build();
    }

    static File file(Context context, String kind, String name) {
        boolean photo = PHOTO.equals(kind) && name.matches("[0-9a-f-]{36}\\.jpg");
        boolean update = UPDATE.equals(kind) && name.matches("fittee-[0-9]+-[a-f0-9]{16}\\.apk");
        boolean backup = BACKUP.equals(kind) && name.matches("Fittee-[0-9-]{10}-[0-9a-f-]{36}\\.json");
        if (!photo && !update && !backup) throw new IllegalArgumentException("未知的应用文件");
        return new File(new File(context.getCacheDir(), kind), name);
    }

    private File resolve(Uri uri) {
        var paths = uri.getPathSegments();
        if (paths.size() != 2) throw new IllegalArgumentException("未知的应用文件");
        return file(getContext(), paths.get(0), paths.get(1));
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolve(uri);
        if (!file.isFile()) throw new FileNotFoundException();
        if (!PHOTO.equals(uri.getPathSegments().get(0)) && !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
    }

    @Override public String getType(Uri uri) {
        String name = resolve(uri).getName();
        if (name.endsWith(".jpg")) return "image/jpeg";
        if (name.endsWith(".json")) return "application/json";
        return "application/vnd.android.package-archive";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        File file = resolve(uri);
        String[] columns = projection == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        var row = cursor.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add(file.getName());
            else if (OpenableColumns.SIZE.equals(column)) row.add(file.length());
            else row.add(null);
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
