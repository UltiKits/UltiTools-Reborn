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
    private long left;
    private Flow.Subscription download;
    private boolean refused;

    private LimitedBody(BodySubscriber<T> body, long limit) {
        this.body = body;
        this.left = limit;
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
        download = subscription;
        body.onSubscribe(subscription);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        if (refused) {
            return;
        }
        for (ByteBuffer buffer : buffers) {
            left -= buffer.remaining();
        }
        if (left < 0) {
            refused = true;
            download.cancel();
            body.onError(new IOException("The answer is longer than allowed"));
        } else {
            body.onNext(buffers);
        }
    }

    @Override
    public void onError(Throwable failure) {
        if (!refused) {
            body.onError(failure);
        }
    }

    @Override
    public void onComplete() {
        if (!refused) {
            body.onComplete();
        }
    }
}
