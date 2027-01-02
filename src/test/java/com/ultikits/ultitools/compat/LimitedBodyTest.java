package com.ultikits.ultitools.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandler;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Each case states what happens, and where Java has {@code BodyHandlers.limiting} it must do the same. */
@DisplayName("a download that is longer than allowed fails")
class LimitedBodyTest {

    private static final int LIMIT = 4;
    private static final String TOO_LONG = "error java.io.IOException: body exceeds capacity: 4";

    static Stream<Arguments> cases() {
        return Stream.of(
                of("exactly the limit", body -> { body.onNext(bytes(4)); body.onComplete(); }, "next 4", "complete"),
                of("the limit in parts", body -> { body.onNext(bytes(3)); body.onNext(bytes(1)); body.onComplete(); },
                        "next 3", "next 1", "complete"),
                of("the limit in one signal of two buffers", body -> { body.onNext(bytes(3, 1)); body.onComplete(); },
                        "next 4", "complete"),
                of("one byte more", body -> body.onNext(bytes(5)), TOO_LONG, "cancel"),
                of("one byte more in a later part", body -> { body.onNext(bytes(4)); body.onNext(bytes(1)); },
                        "next 4", TOO_LONG, "cancel"),
                of("data after the refusal", body -> { body.onNext(bytes(5)); body.onNext(bytes(1)); }, TOO_LONG, "cancel"),
                of("the end after the refusal", body -> { body.onNext(bytes(5)); body.onComplete(); }, TOO_LONG, "cancel"),
                of("a failure after the refusal", body -> { body.onNext(bytes(5)); body.onError(new IOException("lost")); },
                        TOO_LONG, "cancel"),
                of("data after the end", body -> { body.onComplete(); body.onNext(bytes(1)); body.onComplete(); }, "complete"),
                of("data after a failure", body -> { body.onError(new IOException("lost")); body.onNext(bytes(5)); },
                        "error java.io.IOException: lost"),
                of("an empty answer", Flow.Subscriber::onComplete, "complete"),
                of("a second subscription", body -> body.onSubscribe(subscription(new ArrayList<>())), new String[0]));
    }

    @ParameterizedTest
    @MethodSource("cases")
    void endsLikeTheOneInJava(Consumer<BodySubscriber<Void>> signals, List<String> expected) throws Exception {
        var log = new ArrayList<String>();
        play(LimitedBody.of(answer -> new Recorder(log), LIMIT), log, signals);
        assertThat(log).isEqualTo(expected);
        Method original = original();
        if (original != null) {
            var theirs = new ArrayList<String>();
            BodyHandler<Void> recording = answer -> new Recorder(theirs);
            @SuppressWarnings("unchecked")
            var limiting = (BodyHandler<Void>) original.invoke(null, recording, (long) LIMIT);
            play(limiting, theirs, signals);
            assertThat(theirs).as("java.net.http").isEqualTo(expected);
        }
    }

    @Test
    void comparesWithJavaWhereItCan() {
        assumeTrue(Runtime.version().feature() >= 25);
        assertThat(original()).isNotNull();
    }

    @Test
    void refusesARealDownload() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 100_000);
            try (var out = exchange.getResponseBody()) {
                out.write(new byte[100_000]);
            } catch (IOException closed) {
                // The client stopped reading.
            }
        });
        server.start();
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort())).build();
            assertThat(client.send(request, LimitedBody.of(HttpResponse.BodyHandlers.ofByteArray(), 100_000)).body())
                    .hasSize(100_000);
            assertThatThrownBy(
                    () -> client.send(request, LimitedBody.of(HttpResponse.BodyHandlers.ofByteArray(), 99_999)))
                    .isInstanceOf(IOException.class).hasMessageContaining("body exceeds capacity: 99999");
        } finally {
            server.stop(0);
        }
    }

    private static Method original() {
        try {
            return HttpResponse.BodyHandlers.class.getMethod("limiting", BodyHandler.class, long.class);
        } catch (NoSuchMethodException older) {
            return null;
        }
    }

    private static Arguments of(String name, Consumer<BodySubscriber<Void>> signals, String... expected) {
        return Arguments.of(Named.of(name, signals), List.of(expected));
    }

    private static void play(BodyHandler<Void> handler, List<String> log, Consumer<BodySubscriber<Void>> signals) {
        var body = handler.apply(null);
        body.onSubscribe(subscription(log));
        signals.accept(body);
    }

    private static Flow.Subscription subscription(List<String> log) {
        return new Flow.Subscription() {
            @Override
            public void request(long count) {
                // The signals are sent by hand, so nobody waits for a request.
            }

            @Override
            public void cancel() {
                log.add("cancel");
            }
        };
    }

    private static List<ByteBuffer> bytes(int... sizes) {
        return Arrays.stream(sizes).mapToObj(ByteBuffer::allocate).toList();
    }

    private record Recorder(List<String> log) implements BodySubscriber<Void> {
        @Override
        public CompletionStage<Void> getBody() {
            return null;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            // Both implementations pass it on, so there is nothing to compare.
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            log.add("next " + buffers.stream().mapToInt(ByteBuffer::remaining).sum());
        }

        @Override
        public void onError(Throwable failure) {
            log.add("error " + failure);
        }

        @Override
        public void onComplete() {
            log.add("complete");
        }
    }
}
