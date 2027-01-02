package com.ultikits.ultitools.ui.dialog.panel;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.*;
import io.netty.channel.embedded.EmbeddedChannel;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;

/** Run with -Dtest=PackListenerPaperProbe -Dmaven.test.additionalClasspath=/path/to/paper-26.3.jar (build 258). */
class PackListenerPaperProbe {
    @ParameterizedTest
    @CsvSource({"true,true","true,false","false,true","false,false"})
    void paperDispatchesOtherTrafficIntact(boolean neighborFirst, boolean addLast) throws Exception {
        var listener = Class.forName("io.papermc.paper.network.ChannelInitializeListener");
        var holder = Class.forName("io.papermc.paper.network.ChannelInitializeListenerHolder");
        var key = Key.key("neighbor:requests");
        var received = new ByteArrayOutputStream();
        var neighbor = mock(listener, invocation -> {
            Channel channel = invocation.getArgument(0);
            var handler = new ChannelInboundHandlerAdapter() {
                @Override public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                    ByteBuf bytes = (ByteBuf) msg;
                    try { bytes.readBytes(received,bytes.readableBytes()); }
                    finally { bytes.release(); }
                }
            };
            if (addLast) channel.pipeline().addLast(handler);
            else channel.pipeline().addFirst(handler);
            return null;
        });
        var http = new PackHttp(Map.of(SelfHostTest.PANEL,new byte[1],SelfHostTest.EXTRA,new byte[1]), (ignored,ignored2) -> {});
        var packKey = Key.key("ultitools:dialog_packs");
        var has = holder.getMethod("hasListener",Key.class);
        Runnable remove = () -> {};
        try {
            if (!neighborFirst) remove = http.listen();
            holder.getMethod("addListener",Key.class,listener).invoke(null,key,neighbor);
            if (neighborFirst) remove = http.listen();
            assertThat(has.invoke(null,packKey)).isEqualTo(true);
            var requests = List.of("GET /other.zip HTTP/1.1\r\nHost: local\r\n\r\n",
                    "GET /ws HTTP/1.1\r\nHost: local\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n"
                    +"Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n\r\n");
            assertAll(requests.stream().<Executable>map(request -> () -> {
                for (int split : List.of(0,4,5)) {
                    var channel = new EmbeddedChannel();
                    try {
                        holder.getMethod("callListeners",Channel.class).invoke(null,channel);
                        assertThat(channel.pipeline().names()).contains("ultitools-packs");
                        received.reset();
                        if (split > 0) channel.writeInbound(Unpooled.copiedBuffer(request.substring(0,split),US_ASCII));
                        channel.writeInbound(Unpooled.copiedBuffer(request.substring(split),US_ASCII));
                        assertThat(received.toByteArray()).isEqualTo(request.getBytes(US_ASCII));
                        assertThat(channel.outboundMessages()).isEmpty();
                        assertThat(channel.isActive()).isTrue();
                    } finally { channel.finishAndReleaseAll(); }
                }
            }));
        } finally {
            http.close();
            remove.run();
            holder.getMethod("removeListener",Key.class).invoke(null,key);
        }
        assertThat(has.invoke(null,packKey)).isEqualTo(false);
    }
}
