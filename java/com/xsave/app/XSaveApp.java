package com.xsave.app;

import android.app.Application;
import android.content.Context;

public final class XSaveApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        final Context appContext = getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable error) {
                CrashLog.write(appContext, "uncaught@" + thread.getName(), error);
                if (previous != null) {
                    previous.uncaughtException(thread, error);
                } else {
                    android.os.Process.killProcess(android.os.Process.myPid());
                    System.exit(10);
                }
            }
        });
    }
}
