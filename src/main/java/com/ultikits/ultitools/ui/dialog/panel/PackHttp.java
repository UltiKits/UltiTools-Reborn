package com.ultikits.ultitools.ui.dialog.panel;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.handler.codec.ByteToMessageDecoder;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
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
    final BiConsumer<String,String> requested;
    private long nextWrite = System.nanoTime();
    volatile boolean enabled = true;
    volatile boolean broken, proxyProtocol;

    PackHttp(Map<String, byte[]> files, BiConsumer<String,String> requested) {
        this.files = files;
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
        synchronized (this) { remaining = List.copyOf(active.keySet()); }
        remaining.forEach(Channel::close);
    }

    private synchronized boolean admit(Channel channel) {
        if (!enabled || active.size() >= TOTAL) return false;
        var remote = channel.remoteAddress();
        Object ip = remote instanceof InetSocketAddress address ? address.getAddress() : remote;
        if (Collections.frequency(active.values(), ip) >= PER_IP) return false;
        active.put(channel, ip);
        channel.closeFuture().addListener(_ -> {
            synchronized (PackHttp.this) { active.remove(channel); }
        });
        return true;
    }

    private synchronized long reserve(int size) {
        long now = System.nanoTime();
        long wait = Math.max(0, nextWrite - now);
        // Bound reservations left by clients disconnecting before their first write.
        if (wait > TimeUnit.SECONDS.toNanos(1)) return -1;
        nextWrite = now + wait + size * 1_000_000_000L / BYTES_PER_SECOND;
        return wait;
    }

    private final class Request extends ByteToMessageDecoder {
        private ScheduledFuture<?> timer;
        private int scanned, offset;
        private byte[] body;
        private boolean admitted;

        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf buf, List<Object> out) {
            int n = buf.readableBytes(), start = buf.readerIndex();
            if (!ctx.channel().isActive() || body != null) {
                buf.skipBytes(n);
                ctx.close();
                return;
            }
            for (int i = 0; i < Math.min(n,4); i++) {
                if (buf.getByte(start+i) != "GET ".charAt(i)) {
                    ctx.pipeline().remove(this); // Netty forwards the entire unread prefix.
                    return;
                }
            }
            if (timer == null) timer = ctx.executor().schedule(() -> {
                if (admitted) ctx.close();
                else ctx.pipeline().remove(this);
            },4,TimeUnit.SECONDS);
            if (n < 4) return;
            if (!admitted) admitted = admit(ctx.channel());
            if (!admitted || n > 4096) {
                buf.skipBytes(n);
                if (admitted || !enabled) ctx.close();
                else ctx.writeAndFlush(Unpooled.copiedBuffer(
                        "HTTP/1.1 503 Busy\r\nContent-Length: 0\r\nConnection: close\r\n\r\n",
                        StandardCharsets.US_ASCII)).addListener(ChannelFutureListener.CLOSE);
                return;
            }
            for (int i = Math.max(3,scanned); i < n; i++) {
                if (buf.getInt(start+i-3) != 0x0d0a0d0a) continue;
                if (i+1 == n) body = parse(buf.toString(start,n,StandardCharsets.US_ASCII));
                buf.skipBytes(n);
                if (body == null) ctx.close();
                else respond(ctx);
                return;
            }
            scanned = n;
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
                if (parts.length != 2 || !parts[0].matches("[a-zA-Z0-9-]+") || !parts[1].matches("[ -~]*")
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
            long delay = reserve(length + overhead);
            if (delay < 0) {
                ctx.close();
                return;
            }
            ctx.executor().schedule(() -> write(ctx,length),delay,TimeUnit.NANOSECONDS);
        }

        private void write(ChannelHandlerContext ctx, int length) {
            if (!ctx.channel().isActive()) return;
            if (!ctx.channel().isWritable()) {
                ctx.executor().schedule(() -> write(ctx,length),20,TimeUnit.MILLISECONDS);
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
            if (timer != null) timer.cancel(false);
        }
    }
}
