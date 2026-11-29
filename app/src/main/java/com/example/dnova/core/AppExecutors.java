package com.example.dnova.core;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Bounded lifecycle-safe background executors. Prevents any networking, crypto,
 * database, or file I/O from running on the Android main thread.
 */
public final class AppExecutors {

    private final ExecutorService diskIO;
    private final ExecutorService networkIO;
    private final ExecutorService p2pIO;
    private final ScheduledExecutorService scheduler;
    private final Executor mainThread;

    public AppExecutors() {
        this.diskIO = Executors.newSingleThreadExecutor(r -> new Thread(r, "dnova-disk"));
        this.networkIO = Executors.newFixedThreadPool(4, r -> new Thread(r, "dnova-net"));
        this.p2pIO = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "dnova-p2p");
            t.setDaemon(true);
            return t;
        });
        this.scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "dnova-sched");
            t.setDaemon(true);
            return t;
        });
        Handler mainHandler = new Handler(Looper.getMainLooper());
        this.mainThread = mainHandler::post;
    }

    public ExecutorService diskIO() {
        return diskIO;
    }

    public ExecutorService networkIO() {
        return networkIO;
    }

    public ExecutorService p2pIO() {
        return p2pIO;
    }

    public ScheduledExecutorService scheduler() {
        return scheduler;
    }

    public Executor mainThread() {
        return mainThread;
    }
}
