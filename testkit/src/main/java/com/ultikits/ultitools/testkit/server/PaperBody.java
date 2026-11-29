package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.WritableByteChannel;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.LinkedBlockingQueue;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

/** Streams one batch at a time, with a cancellable wait for the next bytes. */
final class PaperBody implements Flow.Subscriber<List<ByteBuffer>>, AutoCloseable {
    private final BlockingQueue<Chunk> chunks = new LinkedBlockingQueue<>();
    private final CompletableFuture<Flow.Subscription> subscription = new CompletableFuture<>();

    @Override
    public void onSubscribe(Flow.Subscription upstream) {
        subscription.complete(upstream);
        upstream.request(1);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        chunks.add(new Chunk(buffers, null));
    }

    @Override
    public void onError(Throwable failure) {
        chunks.add(new Chunk(null, failure));
    }

    @Override
    public void onComplete() {
        chunks.add(new Chunk(null, null));
    }

    void copyTo(WritableByteChannel output, URI uri, Duration idle) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + idle.toNanos();
        while (true) {
            Chunk chunk = chunks.poll(deadline - System.nanoTime(), NANOSECONDS);
            if (chunk == null) {
                throw idleTimeout(uri, idle, null);
            }
            if (chunk.failure() != null) {
                throw new IOException("Could not read the response from " + uri, chunk.failure());
            }
            if (chunk.buffers() == null) {
                return;
            }
            boolean progressed = false;
            for (ByteBuffer buffer : chunk.buffers()) {
                while (buffer.hasRemaining()) {
                    progressed |= output.write(buffer) > 0;
                }
            }
            if (progressed) {
                deadline = System.nanoTime() + idle.toNanos();
            }
            subscription.join().request(1);
        }
    }

    static IOException idleTimeout(URI uri, Duration idle, HttpTimeoutException cause) {
        return new IOException("Paper download made no progress for " + idle.toSeconds() + " s: " + uri, cause);
    }

    @Override
    public void close() {
        subscription.thenAccept(Flow.Subscription::cancel);
    }

    private record Chunk(List<ByteBuffer> buffers, Throwable failure) {
    }
}
