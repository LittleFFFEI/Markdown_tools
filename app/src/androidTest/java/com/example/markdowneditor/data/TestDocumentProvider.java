package com.example.markdowneditor.data;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Objects;

public final class TestDocumentProvider extends ContentProvider {
    public static final String METHOD_SET_LAST_MODIFIED = "set-last-modified";
    public static final String METHOD_SET_WRITE_FAILURE = "set-write-failure";
    public static volatile long reportedLastModified = 1000L;
    public static volatile boolean failWrites = false;

    private File backingFile() {
        return new File(
                Objects.requireNonNull(getContext()).getCacheDir(),
                "document-repository-test.md"
        );
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(
            Uri uri,
            String[] projection,
            String selection,
            String[] selectionArgs,
            String sortOrder
    ) {
        String[] columns = projection != null
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, "last_modified"};
        MatrixCursor cursor = new MatrixCursor(columns);
        Object[] row = new Object[columns.length];
        for (int index = 0; index < columns.length; index++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[index])) {
                row[index] = "demo.md";
            } else if ("last_modified".equals(columns[index])) {
                row[index] = reportedLastModified;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        if (failWrites && mode.contains("w")) {
            throw new FileNotFoundException("simulated write failure");
        }
        int flags = mode.contains("w")
                ? ParcelFileDescriptor.MODE_READ_WRITE
                    | ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE
                : ParcelFileDescriptor.MODE_READ_ONLY;
        return ParcelFileDescriptor.open(backingFile(), flags);
    }

    @Override
    public String getType(Uri uri) {
        return "text/markdown";
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (METHOD_SET_LAST_MODIFIED.equals(method) && arg != null) {
            reportedLastModified = Long.parseLong(arg);
        } else if (METHOD_SET_WRITE_FAILURE.equals(method) && arg != null) {
            failWrites = Boolean.parseBoolean(arg);
        }
        return Bundle.EMPTY;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return backingFile().delete() ? 1 : 0;
    }

    @Override
    public int update(
            Uri uri,
            ContentValues values,
            String selection,
            String[] selectionArgs
    ) {
        return 0;
    }
}
