package com.ultikits.ultitools.ui.dialog.panel;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.*;
import io.netty.channel.*;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.*;
import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

class PackHttpTest {
    final PackHttp http = new PackHttp(Map.of("/a",new byte[80_000]), (ignored,ignored2) -> {});
    final List<EmbeddedChannel> channels = new ArrayList<>();
    static final String GET = "GET /a HTTP/1.1\r\n";
    EmbeddedChannel channel(int ip) {
        var ch = new EmbeddedChannel() {
            @Override protected SocketAddress remoteAddress0() {
                return new InetSocketAddress("127.0.0."+ip, 4000);
            }
        };
        channels.add(ch);
        http.attach(ch);
        return ch;
    }
    void send(EmbeddedChannel ch, String text) {
        ch.writeInbound(Unpooled.copiedBuffer(text,US_ASCII));
    }
    @AfterEach void release() { channels.forEach(EmbeddedChannel::finishAndReleaseAll); }

    @Test void exactGameBytesSurviveEveryMismatchEvenWhenFull() {
        for (int i=0;i<32;i++) send(channel(1+i/4),GET);
        assertThat(channels).allMatch(Channel::isActive);
        var extra = channel(44);
        send(extra,GET);
        assertThat(extra.isOpen()).isFalse();
        for (byte[] bytes : List.of(new byte[]{-2},new byte[]{-2,1},new byte[]{16,0,1},"Gx".getBytes(),
                "GEx".getBytes(),"GETx".getBytes())) {
            var ch = channel(1);
            for (byte b: bytes) ch.writeInbound(Unpooled.wrappedBuffer(new byte[]{b}));
            var buf = Unpooled.buffer();
            while (!ch.inboundMessages().isEmpty()) {
                ByteBuf part = ch.readInbound();
                buf.writeBytes(part);
                part.release();
            }
            assertThat(ByteBufUtil.getBytes(buf)).isEqualTo(bytes);
            buf.release();
            assertThat(ch.isActive()).isTrue();
            send(ch,"GET ");
            ByteBuf next = ch.readInbound();
            assertThat(next.toString(US_ASCII)).isEqualTo("GET ");
            next.release();
        }
        http.close();
        assertThat(channels.subList(0,32)).noneMatch(Channel::isOpen);
    }
    @Test void ipLimitAndAbsoluteReadDeadline() {
        for (int i=0;i<5;i++) send(channel(1),GET);
        assertThat(channels.getLast().isOpen()).isFalse();
        ByteBuf busy = channels.getLast().readOutbound();
        assertThat(busy.toString(US_ASCII)).startsWith("HTTP/1.1 503");
        busy.release();
        var ch = channel(2);
        send(ch,"G");
        ch.advanceTimeBy(3,TimeUnit.SECONDS);
        send(ch,"ET /a ");
        assertThat(ch.isOpen()).isTrue();
        ch.advanceTimeBy(2,TimeUnit.SECONDS);
        ch.runScheduledPendingTasks();
        assertThat(ch.isOpen()).isFalse();
        channels.getFirst().close();
        var next = channel(1);
        send(next,GET);
        assertThat(next.isOpen()).isTrue();
    }
    @Test void mismatchesImmediatelyReturnEveryByteEvenUnderContention() {
        for (int i=0;i<32;i++) send(channel(1+i/4),GET);
        var before = http.interruption;
        for (String mismatch : List.of("GET /b","GET /a?","GET /ab","GET /a/")) {
            var ch = channel(1);
            for (char c : mismatch.toCharArray()) send(ch,String.valueOf(c));
            assertThat(ch.pipeline().get("ultitools-packs")).isNull();
            assertThat(ch.isOpen()).isTrue();
            ByteBuf bytes = ch.readInbound();
            assertThat(bytes.toString(US_ASCII)).isEqualTo(mismatch);
            bytes.release();
            assertThat(ch.outboundMessages()).isEmpty();
        }
        assertThat(http.interruption).isSameAs(before);
    }

    @Test void partialPrefixesNeverReserveSlotsOrCloseWithTheHost() {
        for (int i=0;i<5;i++) send(channel(1),"GET /a");
        var transfer = channel(1);
        send(transfer,GET);
        assertThat(transfer.isOpen()).isTrue();
        http.close();
        assertThat(transfer.isOpen()).isFalse();
        for (var ch : channels.subList(0,5)) {
            send(ch,"bc HTTP/1.1\r\n\r\n"+GET+"\r\n");
            assertThat(ch.isActive()).isTrue();
            ByteBuf buf = ch.readInbound();
            assertThat(buf.toString(US_ASCII)).isEqualTo("GET /abc HTTP/1.1\r\n\r\n"+GET+"\r\n");
            buf.release();
            assertThat(ch.outboundMessages()).isEmpty();
        }
    }

    @Test void eofReturnsAnUndecidedPrefix() {
        var ch = channel(1);
        send(ch,"GET /a");
        ch.finish();
        ByteBuf bytes = ch.readInbound();
        assertThat(bytes).isNotNull();
        assertThat(bytes.toString(US_ASCII)).isEqualTo("GET /a");
        bytes.release();
    }

    @Test void unknownRequestsBypassHeaderAndPipelineLimits() {
        for (String target : List.of("/a?query","/other.zip")) {
            var ch = channel(1);
            String request = "GET "+target+" HTTP/1.1\r\nHost: "+"x".repeat(4096)+"\r\n\r\n"+GET+"\r\n";
            send(ch,request);
            assertThat(ch.isActive()).isTrue();
            ByteBuf buf = ch.readInbound();
            assertThat(buf.toString(US_ASCII)).isEqualTo(request);
            buf.release();
            assertThat(ch.outboundMessages()).isEmpty();
        }
    }

    @Test void attachFailureLeavesTheLoginPipelineIntact() {
        var ch = channel(1);
        http.attach(ch);
        assertThat(http.broken).isTrue();
        send(ch,"login");
        ByteBuf buf = ch.readInbound();
        assertThat(buf.toString(US_ASCII)).isEqualTo("login");
        buf.release();
        assertThat(ch.isActive()).isTrue();
    }

    @Test void packWritesReplaceTheVanillaTimeoutOnlyForDownloads() {
        for (var request : List.of(GET,"GET /other HTTP/1.1\r\n")) {
            var ch = channel(1);
            var timeout = new ChannelInboundHandlerAdapter();
            ch.pipeline().addLast("timeout",timeout);
            send(ch,request+"\r\n");
            assertThat(ch.isActive()).isTrue();
            assertThat(ch.pipeline().get("timeout")).isSameAs(request.equals(GET) ? null : timeout);
        }
    }

    @Test void refuseAnythingButOneBodylessRequest() {
        for (String request : List.of("GET /a HTTP/2\r\n\r\n",
                GET+"Content-Length: 5\r\n\r\n",GET+"Transfer-Encoding: chunked\r\n\r\n",
                GET+"\r\n"+GET+"\r\n",GET+"\r\nx",GET+" Host: x\r\n\r\n",
                GET+"Host: "+"x".repeat(4096)+"\r\n\r\n")) {
            var ch = channel(1);
            send(ch,request);
            assertThat(ch.isOpen()).as(request).isFalse();
            assertThat(ch.outboundMessages()).isEmpty();
        }
    }
    @Test void fragmentedRequestAndWriteDeadline() {
        var ch = channel(1);
        for (char c : (GET+"Host: local\r\n\r\n").toCharArray()) send(ch,""+c);
        assertThat(ch.isActive()).isTrue();
        assertThat(ch.outboundMessages()).isNotEmpty();
        ch.advanceTimeBy(100,TimeUnit.SECONDS);
        ch.runScheduledPendingTasks();
        assertThat(ch.isOpen()).isFalse();
    }
    @Test void partialPrefixDoesNotTimeOutAGameConnection() {
        var ch = channel(1);
        send(ch,"GE");
        ch.advanceTimeBy(5,TimeUnit.SECONDS);
        ch.runScheduledPendingTasks();
        assertThat(ch.isActive()).isTrue();
        ByteBuf first = ch.readInbound();
        assertThat(first.toString(US_ASCII)).isEqualTo("GE");
        first.release();
    }
    @Test void splitBodyAndSplitPipelineCloseWhileWriting() {
        for (String extra : List.of("body", GET)) {
            var ch = channel(1);
            send(ch,GET+"\r\n");
            send(ch,extra);
            assertThat(ch.isOpen()).isFalse();
        }
    }
    @Test void proxyPipelineUntouched() {
        var ch = new EmbeddedChannel();
        channels.add(ch);
        ch.pipeline().addFirst("haproxy-handler",new ChannelInboundHandlerAdapter());
        http.attach(ch);
        send(ch,GET+"\r\n");
        assertThat(ch.inboundMessages()).hasSize(1);
    }

    @Test void realLoopbackServesTheTwoReleasedZipsAtBoundedRate() throws Exception {
        var panel = PanelPack.generate();
        var controls = ControlDelivery.pack();
        var routes = new PackRoutes(panel,controls,false,ignored -> {});
        var group = new NioEventLoopGroup(1);
        try {
            var server = new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<>() {
                    @Override protected void initChannel(Channel ch) { routes.http.attach(ch); }
                }).bind(InetAddress.getLoopbackAddress(),0).sync().channel();
            long start = System.nanoTime();
            for (String path: List.of(SelfHostTest.PANEL,SelfHostTest.EXTRA)) {
                try (var socket = new Socket()) {
                    socket.connect(server.localAddress());
                    socket.setSoTimeout(10000);
                    socket.getOutputStream().write(("GET "+path+" HTTP/1.1\r\nHost: localhost\r\n\r\n").getBytes(US_ASCII));
                    byte[] response = socket.getInputStream().readAllBytes();
                    String text = new String(response,US_ASCII);
                    int split = text.indexOf("\r\n\r\n");
                    byte[] bytes = Arrays.copyOfRange(response,split+4,response.length);
                    assertThat(text.substring(0,split)).contains("Connection: close","Content-Length: "+bytes.length);
                    assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes)))
                        .isEqualTo(path.substring(1,41));
                }
            }
            assertThat(System.nanoTime()-start).isGreaterThan(1_600_000_000L);
            server.close().sync();
        } finally {
            group.shutdownGracefully(0,1,TimeUnit.SECONDS).sync();
        }
    }

    @Test void groupIpv6ByPrefixAndMappedIpv4ByAddress() throws Exception {
        for (int i=1;i<=5;i++) {
            checkLimit(InetAddress.getByName("2001:db8:1:2::"+i),i<=4);
            checkLimit(i<5 ? InetAddress.getByName("192.0.2.1") :
                    Inet6Address.getByAddress(null,HexFormat.of().parseHex("00000000000000000000ffffc0000201"),-1),i<=4);
        }
        checkLimit(InetAddress.getByName("2001:db8:1:3::1"),true);
        checkLimit(InetAddress.getByName("192.0.2.2"),true);
    }
    void checkLimit(InetAddress ip,boolean expected) {
        var ch = new EmbeddedChannel() {
            @Override protected SocketAddress remoteAddress0() { return new InetSocketAddress(ip,4000); }
        };
        channels.add(ch);
        http.attach(ch);
        send(ch,GET);
        assertThat(ch.isOpen()).isEqualTo(expected);
    }
    @Test void briefContentionCanClearBeforeRefusal() {
        for (int i=0;i<4;i++) send(channel(1),GET);
        var fifth=channel(1);
        send(fifth,GET+"\r\n");
        assertThat(fifth.isActive()).isTrue();
        channels.getFirst().close();
        fifth.advanceTimeBy(1,TimeUnit.SECONDS);
        fifth.runScheduledPendingTasks();
        ByteBuf reply=fifth.readOutbound();
        assertThat(reply.toString(US_ASCII)).startsWith("HTTP/1.1 200");
        reply.release();
    }
    @Test void boundedWaitEndsWithBusyAndShutdownReleasesTheQueue() {
        for (int i=0;i<4;i++) send(channel(1),GET);
        for (int i=0;i<5;i++) send(channel(1),GET+"\r\n");
        var refused=channels.getLast();
        assertThat(refused.isOpen()).isFalse();
        ByteBuf full=refused.readOutbound();
        assertThat(full.toString(US_ASCII)).startsWith("HTTP/1.1 503");
        full.release();
        var queued=channels.get(4);
        assertThat(queued.isOpen()).isTrue();
        queued.advanceTimeBy(1,TimeUnit.SECONDS);
        queued.runScheduledPendingTasks();
        ByteBuf busy=queued.readOutbound();
        assertThat(busy.toString(US_ASCII)).startsWith("HTTP/1.1 503");
        busy.release();
        http.close();
        assertThat(channels).noneMatch(Channel::isOpen);
    }
    @Test void disconnectedClientsLeaveNoBacklog() {
        for (int i=0;i<100;i++) {
            var ch=channel(2);
            send(ch,GET+"\r\n");
            ch.close();
        }
        var other=channel(1);
        send(other,GET+"\r\n");
        assertThat(other.isActive()).isTrue();
    }
    @Test void utf8ClientHeadersPreserveTheCorrelationName() throws Exception {
        var name=new java.util.concurrent.atomic.AtomicReference<String>();
        var host=new PackHttp(Map.of("/a",new byte[80000]),(ignored,user)->name.set(user));
        var group=new NioEventLoopGroup(1);
        try {
            var server=new ServerBootstrap().group(group).channel(NioServerSocketChannel.class)
                .childHandler(new ChannelInitializer<>() {
                    @Override protected void initChannel(Channel ch) { host.attach(ch); }
                }).bind("127.0.0.1",0).sync().channel();
            try {
                int port=((InetSocketAddress)server.localAddress()).getPort();
                for (String player : List.of("Steve","小明")) {
                    var url=URI.create("http://127.0.0.1:"+port+"/a").toURL();
                    var c=(HttpURLConnection)url.openConnection(Proxy.NO_PROXY);
                    c.setReadTimeout(5000);
                    c.setRequestProperty("X-Minecraft-Username",player);
                    if (!player.equals("Steve")) c.setRequestProperty("X-Other",player+"\t1");
                    try (var in=c.getInputStream()) { assertThat(in.readAllBytes()).hasSize(80000); }
                    assertThat(name.get()).isEqualTo(player);
                }
            } finally { server.close().sync(); }
        } finally { group.shutdownGracefully(0,1,TimeUnit.SECONDS).sync(); }
    }
}
