package com.lianji.fitlog;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

// A common FIFO keeps writes, pause checkpoints and reads in the next Activity in order.
final class JournalTasks {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(
            work -> new Thread(work, "journal-worker"));
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Activity owner;
    private Store store; // Worker only
    private volatile boolean closed;
    private boolean busy;

    JournalTasks(Activity owner) {
        this.owner = owner;
    }

    <T> void read(Function<Store, T> work, Consumer<T> success, Runnable failure) {
        submit(work, success, failure, false);
    }

    boolean write(Consumer<Store> work, Runnable success) {
        return change(db -> {
            work.accept(db);
            return null;
        }, ignored -> success.run());
    }

    <T> boolean change(Function<Store, T> work, Consumer<T> success) {
        if (busy || closed) return false;
        busy = true;
        submit(work, value -> {
            busy = false;
            success.accept(value);
        }, () -> busy = false, true);
        return true;
    }

    private <T> void submit(Function<Store, T> work, Consumer<T> success, Runnable failure, boolean write) {
        if (closed) return;
        WORKER.execute(() -> {
            if (closed && !write) return;
            try {
                if (store == null) store = new Store(owner.getApplicationContext());
                T result = work.apply(store);
                deliver(() -> success.accept(result));
            } catch (RuntimeException error) {
                Log.e("Lianji", "Journal operation failed", error);
                deliver(() -> {
                    Toast.makeText(owner, write ? "未能保存记录，请检查存储空间后重试。" : "读取记录失败，请重试。",
                            Toast.LENGTH_LONG).show();
                    failure.run();
                });
            }
        });
    }

    private void deliver(Runnable callback) {
        main.post(() -> {
            if (!closed && !owner.isFinishing() && !owner.isDestroyed()) callback.run();
        });
    }

    void checkpoint(Journal.WorkoutDraft draft) {
        // A pending save may still be in the queue. Only the clock anchor is updated.
        if (!closed) submit(db -> {
            db.checkpoint(draft);
            return null;
        }, ignored -> {}, () -> {}, true);
    }

    void close() {
        closed = true;
        WORKER.execute(() -> {
            if (store != null) store.close();
        });
    }
}
