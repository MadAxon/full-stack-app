package com.finapp.feature.csvimport;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public final class CsvTestContentProvider extends ContentProvider {
    private static final String AUTHORITY = "com.finapp.csv-test-provider";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "text/csv";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME});
        cursor.addRow(new Object[]{uri.getLastPathSegment() == null ? "statement.csv" : uri.getLastPathSegment()});
        return cursor;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if ("registerCsv".equals(method)) {
            return writeCsv(arg, extras == null ? null : extras.getString("content"));
        }
        if ("clearCsvFiles".equals(method)) {
            clearCsvFiles();
            return Bundle.EMPTY;
        }
        return super.call(method, arg, extras);
    }

    private Bundle writeCsv(String fileName, String content) {
        if (
            getContext() == null || fileName == null || content == null ||
            !fileName.startsWith("csv-test-") || fileName.contains("/") || fileName.contains("\\")
        ) {
            throw new IllegalArgumentException("CSV file name and content are required");
        }
        File file = new File(getContext().getCacheDir(), fileName);
        try {
            if (!file.getCanonicalFile().getParentFile().equals(getContext().getCacheDir().getCanonicalFile())) {
                throw new IOException("Invalid test CSV file path");
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not write test CSV file", exception);
        }
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (IOException exception) {
            throw new IllegalStateException("Could not write test CSV file", exception);
        }
        Bundle result = new Bundle();
        result.putString(
            "uri",
            new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(fileName).build().toString()
        );
        return result;
    }

    private void clearCsvFiles() {
        if (getContext() == null) return;
        File[] files = getContext().getCacheDir().listFiles((directory, name) -> name.startsWith("csv-test-"));
        if (files == null) return;
        for (File file : files) {
            file.delete();
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String fileName = uri.getLastPathSegment();
        if (fileName == null || getContext() == null) {
            throw new FileNotFoundException(uri.toString());
        }
        File cacheDirectory = getContext().getCacheDir();
        File file = new File(cacheDirectory, fileName);
        try {
            if (!file.getCanonicalFile().getParentFile().equals(cacheDirectory.getCanonicalFile()) || !file.isFile()) {
                throw new FileNotFoundException(uri.toString());
            }
        } catch (IOException exception) {
            throw new FileNotFoundException(uri.toString());
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    public static Uri registerCsv(String fileName, String content) throws IOException {
        String safeName = "csv-test-" + UUID.randomUUID() + "-" + fileName;
        Bundle extras = new Bundle();
        extras.putString("content", content);
        Bundle result = InstrumentationRegistry.getInstrumentation().getTargetContext()
            .getContentResolver()
            .call(AUTHORITY, "registerCsv", safeName, extras);
        if (result == null || result.getString("uri") == null) {
            throw new IOException("Could not register test CSV file");
        }
        return Uri.parse(result.getString("uri"));
    }

    public static void clear() {
        InstrumentationRegistry.getInstrumentation().getTargetContext()
            .getContentResolver()
            .call(AUTHORITY, "clearCsvFiles", null, null);
    }
}
