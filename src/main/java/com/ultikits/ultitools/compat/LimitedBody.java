package com.ultikits.ultitools.compat;

import java.io.IOException;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import org.jetbrains.annotations.ApiStatus;

/** {@code HttpResponse.BodyHandlers.limiting}, which Java has from version 25: a longer body fails the request. */
@ApiStatus.Internal
public final class LimitedBody<T> implements BodySubscriber<T> {

    private final BodySubscriber<T> body;
    private final long limit;
    private long received;
    private Flow.Subscription download;
    private boolean ended;

    private LimitedBody(BodySubscriber<T> body, long limit) {
        this.body = body;
        this.limit = limit;
    }

    public static <T> BodyHandler<T> of(BodyHandler<T> handler, long limit) {
        return answer -> new LimitedBody<>(handler.apply(answer), limit);
    }

    @Override
    public CompletionStage<T> getBody() {
        return body.getBody();
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
        if (download != null) {
            subscription.cancel();
            return;
        }
        download = subscription;
        body.onSubscribe(subscription);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        if (ended) {
            return;
        }
        for (ByteBuffer buffer : buffers) {
            received += buffer.remaining();
        }
        if (received <= limit) {
            body.onNext(buffers);
        } else {
            onError(new IOException("body exceeds capacity: " + limit));
            download.cancel();
        }
    }

    @Override
    public void onError(Throwable failure) {
        if (!ended) {
            ended = true;
            body.onError(failure);
        }
    }

    @Override
    public void onComplete() {
        if (!ended) {
            ended = true;
            body.onComplete();
        }
    }
}
