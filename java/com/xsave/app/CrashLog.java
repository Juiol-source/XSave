package com.xsave.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/** Writes uncaught exceptions and occasional diagnostics to user-visible files. */
final class CrashLog {
    private CrashLog() {}

    static void write(Context context, String where, Throwable error) {
        String text = "time=" + System.currentTimeMillis() + "\nwhere=" + where + "\n\n"
                + stackTrace(error);
        try {
            File internal = new File(context.getFilesDir(), "last-crash.txt");
            try (FileOutputStream out = new FileOutputStream(internal)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
        writeText(context, "xsave-crash", text);
    }

    static void writeText(Context context, String namePrefix, String text) {
        try {
            ContentResolver resolver = context.getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME,
                    namePrefix + "-" + System.currentTimeMillis() + ".txt");
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/XSaverDebug");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return;
            try (OutputStream out = resolver.openOutputStream(uri, "w")) {
                if (out == null) return;
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
        } catch (Throwable ignored) {
        }
    }

    static String stackTrace(Throwable error) {
        if (error == null) return "";
        StringWriter sw = new StringWriter();
        error.printStackTrace(new PrintWriter(sw));
        return sw.toString();
    }
}
