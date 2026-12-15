package de.danoeh.antennapod.playback.service.skip;

import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SkipTask {
    interface CancelAction {
        boolean cancel();
    }

    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final SkipTask delegate;
    private final CancelAction cancelAction;
    private volatile Future<?> future;
    private volatile Runnable cancellationListener;
    private volatile boolean complete;

    SkipTask() {
        this(null, null);
    }

    private SkipTask(SkipTask delegate, CancelAction cancelAction) {
        this.delegate = delegate;
        this.cancelAction = cancelAction;
    }

    static SkipTask scoped(SkipTask target, CancelAction action) {
        return new SkipTask(target, action);
    }

    void attach(Future<?> taskFuture) {
        future = taskFuture;
        if (cancelled.get()) {
            taskFuture.cancel(true);
        }
    }

    boolean isCancellationRequested() {
        return cancelled.get() || Thread.currentThread().isInterrupted();
    }

    public boolean cancel() {
        if (delegate != null) {
            cancelled.set(true);
            return cancelAction != null && cancelAction.cancel();
        }
        if (cancelled.compareAndSet(false, true)) {
            Runnable listener = cancellationListener;
            if (listener != null) {
                listener.run();
            }
        }
        Future<?> taskFuture = future;
        return taskFuture == null || taskFuture.cancel(true);
    }

    void setCancellationListener(Runnable listener) {
        cancellationListener = listener;
        if (cancelled.get()) {
            listener.run();
        }
    }

    public boolean isCancelled() {
        if (delegate != null) {
            return cancelled.get() || delegate.isCancelled();
        }
        return cancelled.get() || (future != null && future.isCancelled());
    }

    public boolean isDone() {
        if (delegate != null) {
            return cancelled.get() || delegate.isDone();
        }
        return complete || isCancelled();
    }

    void complete() {
        complete = true;
    }

    void retry() {
        complete = false;
        future = null;
    }
}
