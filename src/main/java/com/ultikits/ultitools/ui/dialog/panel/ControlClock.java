package com.ultikits.ultitools.ui.dialog.panel;

import io.netty.channel.*;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Map;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** One dialog on one connection. Only the event loop mutates the packet offset. */
final class ControlClock extends ChannelOutboundHandlerAdapter {
    private final Player player;
    private final Channel channel;
    private final int band;
    private final Packets packets;

    private ScheduledTask task;
    private long last;
    private long offset;
    private boolean closed;
    private boolean shown;
    private volatile boolean replaced;
    private Object original;

    static final class Packets {
        private final Method time;
        private final Method clocks;
        private final Constructor<?> packet;

        Packets(Class<?> type) throws ReflectiveOperationException {
            time = type.getMethod("gameTime");
            clocks = type.getMethod("clockUpdates");
            packet = type.getConstructor(long.class, Map.class);
        }

        Object translate(Object msg, long delta) throws ReflectiveOperationException {
            if (delta == 0 || !time.getDeclaringClass().isInstance(msg)) return msg;
            return packet.newInstance((long) time.invoke(msg) - delta, clocks.invoke(msg));
        }
    }
    // gcd(131072, 24000) = 64. Each 64-tick window has exactly one representative
    // in the 375 possible phases. 191 + 254 + 300 delayed client ticks < 750.
    static long shift(long now, int band) {
        if (now < 0 || band < 0 || band >= 32) throw new IllegalArgumentException("Invalid clock phase");
        long base = Math.multiplyExact(now / 49_152_000 + 2, 49_152_000L);
        for (int i = 0; i < 375; i++) {
            long delta = Math.addExact(base, i * 131072L);
            int phase = Math.floorMod(now - delta, 24000) - 750 * band;
            if (phase >= 128 && phase < 192) return delta;
        }
        throw new IllegalStateException("Missing clock phase");
    }

    ControlClock(Player player, int band) throws ReflectiveOperationException {
        this.player = player;
        this.band = band;
        Object listener = field(call(player, "getHandle"), "connection");
        channel = (Channel) field(field(listener, "connection"), "channel");
        var type = Class.forName("net.minecraft.network.protocol.game.ClientboundSetTimePacket");
        packets = new Packets(type);
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        return target.getClass().getMethod(method).invoke(target);
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        return target.getClass().getField(name).get(target);
    }

    private Object snapshot() throws ReflectiveOperationException {
        var handle = call(player, "getHandle");
        var manager = call(call(handle, "level"), "clockManager");
        var full = manager.getClass().getMethod("createFullSyncPacket",
                Class.forName("net.minecraft.server.level.ServerPlayer")).invoke(manager, handle);
        if (((Map<?,?>) packets.clocks.invoke(full)).isEmpty()) throw new IllegalStateException("Missing clock state");
        return full;
    }

    void start(Plugin plugin) throws ReflectiveOperationException {
        var first = snapshot();
        last = (long) packets.time.invoke(first);
        long initial = shift(last, band);
        task = player.getScheduler().runAtFixedRate(plugin, ignored -> refresh(), () -> detach(null), 5, 5);
        if (task == null) return;
        channel.eventLoop().execute(() -> {
            if (!channel.isActive() || channel.pipeline().context("encoder") == null) return;
            channel.pipeline().addAfter("encoder", "ultitools_form_clock", this);
            original = first;
            offset = initial;
            channel.writeAndFlush(first);
        });
    }

    private void refresh() {
        if (closed) return;
        if (replaced) {
            stop();
            return;
        }
        try {
            var full = snapshot();
            long now = (long) packets.time.invoke(full);
            if (now >= last && now - last < 250) return;
            long next = shift(now, band);
            last = now;
            channel.eventLoop().execute(() -> {
                if (channel.pipeline().context(this) == null) return;
                original = full;
                offset = next;
                channel.writeAndFlush(full);
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            stop();
        }
    }

    @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
        Object outgoing = msg;
        try {
            String name = msg.getClass().getName();
            boolean show = name.equals("net.minecraft.network.protocol.common.ClientboundShowDialogPacket");
            if ((show && shown) || name.equals("net.minecraft.network.protocol.common.ClientboundClearDialogPacket")) {
                replaced = true;
                ctx.write(original);
                ctx.pipeline().remove(this);
            } else {
                if (show) shown = true;
                outgoing = packets.translate(msg,offset);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            ctx.pipeline().remove(this);
        }
        ctx.write(outgoing, promise);
    }

    void stop() {
        if (closed) return;
        closed = true;
        if (task != null) task.cancel();
        Object full = null;
        try {
            if (player.isOnline()) full = snapshot();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // Resume normal server updates even if the player has already retired.
        }
        detach(full);
    }

    private void detach(Object full) {
        if (!channel.isOpen()) return;
        channel.eventLoop().execute(() -> {
            if (channel.pipeline().context(this) == null) return;
            channel.pipeline().remove(this);
            if (full != null && channel.isActive()) channel.writeAndFlush(full);
        });
    }
}
