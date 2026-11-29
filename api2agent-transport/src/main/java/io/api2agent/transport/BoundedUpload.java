package io.api2agent.transport;

import jakarta.servlet.AsyncContext;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

public final class BoundedUpload implements ReadListener, AsyncListener {
    @FunctionalInterface
    public interface Dispatch {
        void accept(byte[] bytes) throws IOException;
    }

    private final HttpServletRequest request;
    private final int maximum;
    private final Duration timeout;
    private final Dispatch dispatch;
    private final Runnable release;
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final AtomicBoolean claimed = new AtomicBoolean();
    private final byte[] buffer = new byte[8192];
    private final long started = System.nanoTime();
    private ServletInputStream input;
    private AsyncContext async;

    public BoundedUpload(HttpServletRequest request, int maximum, Duration timeout, Dispatch dispatch, Runnable release) {
        this.request = request;
        this.maximum = maximum;
        this.timeout = timeout;
        this.dispatch = dispatch;
        this.release = release;
    }

    public void start(HttpServletResponse response) throws IOException {
        input = request.getInputStream();
        async = request.startAsync(request, response);
        try {
            async.setTimeout(timeout.toMillis());
            async.addListener(this);
            input.setReadListener(this);
        } catch (RuntimeException unavailable) {
            finish(500);
        }
    }

    @Override
    public void onDataAvailable() throws IOException {
        while (!claimed.get() && input.isReady() && !input.isFinished()) {
            if (expired()) {
                finish(408);
                return;
            }
            int count = input.read(buffer, 0, Math.min(buffer.length, maximum - bytes.size() + 1));
            if (count <= 0) {
                return;
            }
            if (count > maximum - bytes.size()) {
                finish(413);
                return;
            }
            bytes.write(buffer, 0, count);
        }
    }

    @Override
    public void onAllDataRead() {
        if (expired()) {
            finish(408);
        } else if (claimed.compareAndSet(false, true)) {
            try {
                dispatch.accept(bytes.toByteArray());
            } catch (IOException | RuntimeException failed) {
                status(500);
            } finally {
                complete();
            }
        }
    }

    private boolean expired() {
        return System.nanoTime() - started >= timeout.toNanos();
    }

    @Override
    public void onError(Throwable failure) {
        finish(400);
    }

    @Override
    public void onError(AsyncEvent event) {
        finish(400);
    }

    @Override
    public void onTimeout(AsyncEvent event) {
        finish(408);
    }

    @Override
    public void onStartAsync(AsyncEvent event) {}

    @Override
    public void onComplete(AsyncEvent event) {}

    private void finish(int status) {
        if (claimed.compareAndSet(false, true)) {
            try {
                status(status);
            } finally {
                complete();
            }
        }
    }

    private void status(int code) {
        var response = (HttpServletResponse) async.getResponse();
        if (!response.isCommitted()) {
            response.resetBuffer();
            response.setStatus(code);
        }
    }

    private void complete() {
        try {
            async.complete();
        } finally {
            release.run();
        }
    }
}
