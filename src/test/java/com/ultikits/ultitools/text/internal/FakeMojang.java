package com.ultikits.ultitools.text.internal;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Mojang's file chain on a loopback port, with faults for single paths. */
public final class FakeMojang implements AutoCloseable {
    public static final String VERSION = "26.3";

    enum Fault { NONE, CORRUPT, OVERSIZED, TRUNCATED, STALLED, UNAVAILABLE, REDIRECT, HELD }

    final List<String> requests = new CopyOnWriteArrayList<>();
    final List<String> agents = new CopyOnWriteArrayList<>();
    volatile Fault languageFault = Fault.NONE;
    volatile Fault manifestFault = Fault.NONE;
    private final Map<String, byte[]> files = new ConcurrentHashMap<>();
    private final CountDownLatch stall = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final HttpServer server;

    public FakeMojang(Map<String, String> languages) throws Exception {
        // nosemgrep: java_ssrf_rule-SSRF -- loopback test server.
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", this::answer);
        server.start();
        publish(languages);
    }

    private void publish(Map<String, String> languages) throws Exception {
        var objects = new StringJoiner(",", "{\"objects\":{", "}}");
        for (var language : languages.entrySet()) {
            byte[] bytes = language.getValue().getBytes(StandardCharsets.UTF_8);
            String hash = sha1(bytes);
            files.put("/assets/" + hash.substring(0, 2) + "/" + hash, bytes);
            objects.add("\"minecraft/lang/" + language.getKey() + ".json\":{\"hash\":\"" + hash + "\",\"size\":"
                    + bytes.length + "}");
        }
        String index = put("/index.json", objects.toString());
        String details = put("/26.3.json", "{\"assetIndex\":{\"id\":\"34\",\"sha1\":\"" + index + "\",\"url\":\""
                + base() + "/index.json\"}}");
        put("/manifest.json", "{\"versions\":[{\"id\":\"26.4\",\"url\":\"x\",\"sha1\":\"x\"},{\"id\":\"" + VERSION
                + "\",\"url\":\"" + base() + "/26.3.json\",\"sha1\":\"" + details + "\"}]}");
    }

    private String put(String path, String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        files.put(path, bytes);
        return sha1(bytes);
    }

    static String sha1(byte[] bytes) throws Exception {
        // nosemgrep: java.lang.security.audit.crypto.use-of-sha1.use-of-sha1, java_crypto_rule-WeakMessageDigest -- Mojang's protocol.
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes));
    }

    private String base() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

    LanguageFiles.Source source(Duration timeout) {
        return new LanguageFiles.Source(URI.create(base() + "/manifest.json"), base() + "/assets/",
                address -> "127.0.0.1".equals(address.getHost()), timeout);
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(path);
        agents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
        byte[] body = files.get(path);
        Fault fault = path.startsWith("/assets/") ? languageFault
                : "/manifest.json".equals(path) ? manifestFault : Fault.NONE;
        try (exchange) {
            switch (fault) {
                case NONE -> send(exchange, body, body.length);
                case CORRUPT -> send(exchange, new String(body, StandardCharsets.UTF_8).replace("item", "itam")
                        .getBytes(StandardCharsets.UTF_8), body.length);
                case OVERSIZED -> send(exchange, java.util.Arrays.copyOf(body, body.length + 1), 0);
                case TRUNCATED -> send(exchange, java.util.Arrays.copyOf(body, body.length / 2), body.length);
                case UNAVAILABLE -> exchange.sendResponseHeaders(503, -1);
                case REDIRECT -> {
                    exchange.getResponseHeaders().add("Location", base() + "/elsewhere");
                    exchange.sendResponseHeaders(302, -1);
                }
                case HELD -> {
                    stall.await();
                    send(exchange, body, body.length);
                }
                case STALLED -> {
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body, 0, 1);
                    exchange.getResponseBody().flush();
                    stall.await();
                }
                default -> throw new AssertionError(fault);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void send(HttpExchange exchange, byte[] bytes, long announced) throws IOException {
        exchange.sendResponseHeaders(200, announced);
        exchange.getResponseBody().write(bytes);
    }

    /** Completes held answers and breaks off stalled ones. */
    void release() { stall.countDown(); }

    @Override public void close() {
        release();
        server.stop(0);
        threads.shutdownNow();
    }
}
