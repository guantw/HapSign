package io.github.guantw.hapsign;

import java.util.concurrent.atomic.AtomicBoolean;

final class Cancellation {
    private final AtomicBoolean requested = new AtomicBoolean();

    void cancel() { requested.set(true); }
    boolean requested() { return requested.get(); }
    void check() {
        if (requested.get() || Thread.currentThread().isInterrupted()) throw new Cancelled();
    }

    static final class Cancelled extends RuntimeException {
        Cancelled() { super("操作已取消"); }
    }
}
