package io.api2agent.rest;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

final class Deadline implements AutoCloseable {
    private final long end;
    private Socket socket;
    private boolean closed;

    Deadline(Duration budget) {
        end = System.nanoTime() + budget.toNanos();
    }

    long remaining() {
        return end - System.nanoTime();
    }

    int millis() throws SocketTimeoutException {
        long left = remaining();
        if (left <= 0 || Thread.currentThread().isInterrupted()) {
            throw new SocketTimeoutException();
        }
        return (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(left));
    }

    synchronized void register(Socket candidate) throws IOException {
        if (closed || remaining() <= 0) {
            candidate.close();
            throw new SocketTimeoutException();
        }
        socket = candidate;
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
