package com.ultikits.ultitools.testkit.server;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.DefaultEventLoopGroup;
import io.netty.channel.local.LocalAddress;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalServerChannel;
import io.netty.util.AttributeKey;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class PlayerChannelTest {
    @Test
    void onlyServersBefore263ReadTheChannelAddress() {
        assertThat(List.of("1.21.8", "1.21.11", "26.1.2", "26.2")).allMatch(ProbeClient::readsChannelAddress);
        assertThat(List.of("26.3", "26.3.1", "26.4.1", "26.10")).noneMatch(ProbeClient::readsChannelAddress);
    }

    @Test
    void hasAnIpAddressAndOtherwiseActsAsTheChannelItWraps() throws Exception {
        var group = new DefaultEventLoopGroup(2);
        var accepted = new LinkedBlockingQueue<Channel>();
        var received = new LinkedBlockingQueue<Object>();
        try {
            var server = new ServerBootstrap().group(group).channel(LocalServerChannel.class)
                    .childHandler(new ChannelInboundHandlerAdapter() {
                        @Override
                        public void channelActive(ChannelHandlerContext context) {
                            accepted.add(context.channel());
                        }
                    }).bind(LocalAddress.ANY).sync().channel();
            var client = new Bootstrap().group(group).channel(LocalChannel.class).handler(new ChannelInboundHandlerAdapter() {
                @Override
                public void channelRead(ChannelHandlerContext context, Object message) {
                    received.add(message);
                }
            }).connect(server.localAddress()).sync().channel();
            Channel real = next(accepted);
            // nosemgrep: java_ssrf_rule-SSRF -- A label on the in-memory channel; nothing connects to it.
            var address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 1);
            Channel addressed = wrap(real, address);

            // The server recognizes an in-memory connection by this type.
            assertThat(addressed).isInstanceOf(LocalServerChannel.class);
            assertThat(addressed.remoteAddress()).isSameAs(address);
            assertThat(addressed.localAddress()).isEqualTo(real.localAddress());
            assertThat(addressed.pipeline()).isSameAs(real.pipeline());
            assertThat(addressed.eventLoop()).isSameAs(real.eventLoop());
            assertThat(addressed.config()).isSameAs(real.config());
            assertThat(addressed.isOpen() && addressed.isActive() && addressed.isWritable()).isTrue();
            AttributeKey<String> key = AttributeKey.valueOf("ultitools-test");
            addressed.attr(key).set("kept");
            assertThat(real.attr(key).get()).isEqualTo("kept");

            addressed.writeAndFlush("packet", addressed.voidPromise());
            assertThat(next(received)).isEqualTo("packet");
            addressed.close().sync();
            assertThat(client.closeFuture().await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(addressed.isOpen()).isFalse();
            assertThat(real.isOpen()).isFalse();
        } finally {
            group.shutdownGracefully(0, 5, TimeUnit.SECONDS).sync();
        }
    }

    private static <T> T next(BlockingQueue<T> queue) throws InterruptedException {
        T value = queue.poll(5, TimeUnit.SECONDS);
        assertThat(value).isNotNull();
        return value;
    }

    private static Channel wrap(Channel channel, InetSocketAddress address) throws ReflectiveOperationException {
        var loader = new ClassLoader(PlayerChannelTest.class.getClassLoader()) {
            Class<?> define(byte[] bytes) {
                return defineClass(PlayerChannel.NAME, bytes, 0, bytes.length);
            }
        };
        return (Channel) loader.define(PlayerChannel.bytes()).getConstructors()[0].newInstance(channel, address);
    }
}
