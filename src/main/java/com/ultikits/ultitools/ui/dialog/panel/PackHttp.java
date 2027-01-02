package com.ultikits.ultitools.ui.dialog.panel;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.handler.codec.ByteToMessageDecoder;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import net.kyori.adventure.key.Key;

/** The event loop owns each request. Only admission and the shared bandwidth clock need a lock. */
final class PackHttp {
    // 20 cold joins x 2.1 MB at 10 Mbit/s take ~34 s. Allow 32 with headroom for slow
    // readers (90 s), including four behind one NAT without letting one IP fill the pool.
    private static final int TOTAL = 32, PER_IP = 4, BYTES_PER_SECOND = 1_250_000;
    private final Map<Channel, Object> active = new IdentityHashMap<>();
    private final Map<String, byte[]> files;
    private final String[] prefixes;
    final BiConsumer<String,String> requested;
    private final LinkedHashSet<Channel> ready = new LinkedHashSet<>();
    private final Set<Channel> waiting = java.util.concurrent.ConcurrentHashMap.newKeySet();
    volatile Object interruption = new Object(); // A refused partial GET has no player identity.
    private long nextWrite = System.nanoTime();
    volatile boolean enabled = true;
    volatile boolean broken, proxyProtocol;

    PackHttp(Map<String, byte[]> files, BiConsumer<String,String> requested) {
        this.files = files;
        prefixes = files.keySet().stream().map(path -> "GET "+path+" ").toArray(String[]::new);
        this.requested = requested;
    }

    Runnable listen() throws ReflectiveOperationException {
        var name = "io.papermc.paper.network.ChannelInitializeListener";
        var listener = Class.forName(name);
        listener.getMethod("afterInitChannel", Channel.class);
        var holder = Class.forName(name + "Holder");
        var key = Key.key("ultitools:dialog_packs");
        if ((boolean) holder.getMethod("hasListener",Key.class).invoke(null,key))
            throw new IllegalStateException("Dialog pack listener already installed");
        var remove = holder.getMethod("removeListener", Key.class);
        var callback = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return method.invoke(this,args);
            attach((Channel) args[0]);
            return null;
        });
        holder.getMethod("addListener", Key.class, listener).invoke(null, key, callback);
        return () -> {
            try { remove.invoke(null, key); }
            catch (ReflectiveOperationException | LinkageError ignored) { broken = true; }
        };
    }

    void attach(Channel ch) {
        try {
            if (ch.pipeline().get("haproxy-handler") != null) proxyProtocol = true;
            if (enabled && !broken && !proxyProtocol)
                ch.pipeline().addFirst("ultitools-packs", new Request());
        } catch (RuntimeException | LinkageError unavailable) {
            broken = true;
        }
    }

    void close() {
        enabled = false;
        List<Channel> remaining;
        interruption = new Object();
        synchronized (this) { remaining = new ArrayList<>(active.keySet()); remaining.addAll(waiting); }
        remaining.forEach(Channel::close);
    }

    private synchronized boolean admit(Channel channel) {
        if (!enabled || active.size() >= TOTAL) return false;
        var remote = channel.remoteAddress();
        Object ip = remote;
        if (remote instanceof InetSocketAddress address) {
            var bytes = ByteBuffer.wrap(address.getAddress().getAddress());
            boolean mapped = bytes.capacity() == 16 && bytes.getLong(0) == 0 && bytes.getInt(8) == 65535;
            ip = mapped ? bytes.position(12) : bytes.limit(Math.min(8,bytes.capacity()));
        }
        if (Collections.frequency(active.values(), ip) >= PER_IP) return false;
        active.put(channel, ip);
        channel.closeFuture().addListener(ignored -> {
            synchronized (PackHttp.this) { active.remove(channel); ready.remove(channel); }
        });
        return true;
    }

    private synchronized boolean enqueue(Channel ch) {
        return enabled && waiting.size() < PER_IP && waiting.add(ch);
    }

    // Charge only the next writable channel. Disconnects leave no future reservations.
    private synchronized long delay(Channel ch, int size) {
        if (!ch.isWritable()) {
            ready.remove(ch);
            return 20_000_000L;
        }
        ready.add(ch);
        long now = System.nanoTime();
        if (ready.getFirst() != ch) return Math.max(2_000_000L,nextWrite-now);
        if (nextWrite > now) return nextWrite-now;
        ready.remove(ch);
        nextWrite = now + size * 1_000_000_000L / BYTES_PER_SECOND;
        return 0;
    }

    // Peek through the space after the path. Even a query or a longer filename belongs downstream.
    private int prefixLength(ByteBuf buf) {
        for (String prefix : prefixes) {
            int n = Math.min(prefix.length(),buf.readableBytes());
            int i = 0;
            while (i < n && buf.getByte(buf.readerIndex()+i) == prefix.charAt(i)) i++;
            if (i == n) return prefix.length();
        }
        return 0;
    }

    private final class Request extends ByteToMessageDecoder {
        private ScheduledFuture<?> timer;
        private int scanned, offset;
        private byte[] body;
        private boolean admitted;

        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf buf, List<Object> out) {
            int n = buf.readableBytes(), start = buf.readerIndex();
            if (body != null || (admitted && !ctx.channel().isActive())) {
                buf.skipBytes(n);
                ctx.close();
                return;
            }
            if (!admitted) {
                int length = prefixLength(buf);
                if (length == 0 || !enabled || !ctx.channel().isActive()) {
                    ctx.pipeline().remove(this); // Netty forwards the entire unread prefix.
                    return;
                }
                if (timer == null) timer = ctx.executor().schedule(() -> {
                    if (admitted) ctx.close();
                    else ctx.pipeline().remove(this);
                },4,TimeUnit.SECONDS);
                if (n < length) return;
                admitted = admit(ctx.channel());
            }
            if (n > 4096) { buf.skipBytes(n); ctx.close(); return; }
            for (int i = Math.max(3,scanned); i < n; i++) {
                if (buf.getInt(start+i-3) != 0x0d0a0d0a) continue;
                if (i+1 == n) body = parse(buf.toString(start,n,StandardCharsets.UTF_8));
                buf.skipBytes(n);
                if (body == null) ctx.close();
                else if (admitted) respond(ctx);
                else if (enqueue(ctx.channel())) {
                    timer.cancel(false);
                    timer = ctx.executor().schedule(() -> {
                        if (waiting.remove(ctx.channel()) && ctx.channel().isActive() && admit(ctx.channel())) respond(ctx);
                        else busy(ctx);
                    },250,TimeUnit.MILLISECONDS);
                } else busy(ctx);
                return;
            }
            if (!admitted) {
                buf.skipBytes(n);
                busy(ctx);
            } else scanned = n;
        }

        private void busy(ChannelHandlerContext ctx) {
            interruption = new Object();
            ctx.writeAndFlush(Unpooled.copiedBuffer("HTTP/1.1 503 Busy\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                    StandardCharsets.US_ASCII)).addListener(ChannelFutureListener.CLOSE);
        }

        private byte[] parse(String request) {
            var lines = request.split("\r\n");
            var first = lines[0].split(" ", -1);
            if (first.length != 3 || !first[2].matches("HTTP/1[.][01]")) return null;
            var data = files.get(first[1]);
            if (data == null) return null;
            String user = "";
            for (int i = 1; i < lines.length; i++) {
                var parts = lines[i].split(":",2);
                if (parts.length != 2 || !parts[0].matches("[a-zA-Z0-9-]+") || !parts[1].matches("[^\\r\\n\\x00]*")
                        || parts[0].equalsIgnoreCase("Transfer-Encoding") || parts[0].equalsIgnoreCase("Content-Length")) return null;
                if (parts[0].equalsIgnoreCase("X-Minecraft-Username")) user = parts[1].trim();
            }
            requested.accept(first[1],user);
            return data;
        }

        private void respond(ChannelHandlerContext ctx) {
            timer.cancel(false);
            timer = ctx.executor().schedule(() -> { ctx.close(); },90,TimeUnit.SECONDS);
            if (ctx.pipeline().get("timeout") != null) ctx.pipeline().remove("timeout");
            var head = "HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nConnection: close\r\nContent-Length: "+body.length+"\r\n\r\n";
            ctx.write(Unpooled.copiedBuffer(head,StandardCharsets.US_ASCII));
            chunk(ctx,head.length());
        }

        private void chunk(ChannelHandlerContext ctx, int overhead) {
            if (!ctx.channel().isActive()) return;
            int length = Math.min(16384,body.length-offset);
            long delay = delay(ctx.channel(),length + overhead);
            if (delay > 0) {
                ctx.executor().schedule(() -> chunk(ctx,overhead),delay,TimeUnit.NANOSECONDS);
                return;
            }
            var result = ctx.writeAndFlush(Unpooled.wrappedBuffer(body,offset,length));
            offset += length;
            result.addListener(f -> {
                if (!f.isSuccess() || offset == body.length) ctx.close();
                else chunk(ctx,0);
            });
        }

        @Override protected void handlerRemoved0(ChannelHandlerContext ctx) {
            if (admitted && body == null) interruption = new Object();
            waiting.remove(ctx.channel());
            if (timer != null) timer.cancel(false);
        }
    }
}
