package com.vexsoftware.votifier.net.protocol;

import com.vexsoftware.votifier.net.VotifierSession;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.haproxy.HAProxyMessageDecoder;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

public class HAProxyMessageHandlerTest {
    private EmbeddedChannel createChannel() {
        EmbeddedChannel channel = new EmbeddedChannel(new HAProxyMessageDecoder(), new HAProxyMessageHandler());
        channel.attr(VotifierSession.KEY).set(new VotifierSession());
        return channel;
    }

    @Test
    public void recordsForwardedAddressAndPassesPayloadThrough() {
        EmbeddedChannel channel = createChannel();
        ByteBuf buf = Unpooled.copiedBuffer(
                "PROXY TCP4 203.0.113.7 10.0.0.1 45678 8192\r\npayload", StandardCharsets.US_ASCII);
        channel.writeInbound(buf);

        VotifierSession session = channel.attr(VotifierSession.KEY).get();
        InetSocketAddress forwarded = (InetSocketAddress) session.getForwardedRemoteAddress();
        assertNotNull(forwarded);
        assertEquals("203.0.113.7", forwarded.getAddress().getHostAddress());
        assertEquals(45678, forwarded.getPort());
        assertEquals(forwarded, VotifierSession.getRemoteAddress(channel));

        // the vote payload after the header must reach the rest of the pipeline
        ByteBuf remaining = channel.readInbound();
        assertEquals("payload", remaining.toString(StandardCharsets.US_ASCII));
        remaining.release();

        // both PROXY protocol handlers remove themselves once the header is consumed
        assertNull(channel.pipeline().get(HAProxyMessageDecoder.class));
        assertNull(channel.pipeline().get(HAProxyMessageHandler.class));
    }

    @Test
    public void fallsBackToSocketAddressWhenNoSourcePresent() {
        EmbeddedChannel channel = createChannel();
        ByteBuf buf = Unpooled.copiedBuffer("PROXY UNKNOWN\r\npayload", StandardCharsets.US_ASCII);
        channel.writeInbound(buf);

        VotifierSession session = channel.attr(VotifierSession.KEY).get();
        assertNull(session.getForwardedRemoteAddress());
        assertEquals(channel.remoteAddress(), VotifierSession.getRemoteAddress(channel));

        ByteBuf remaining = channel.readInbound();
        assertEquals("payload", remaining.toString(StandardCharsets.US_ASCII));
        remaining.release();
    }

    @Test
    public void withoutHandlerSocketAddressIsUsed() {
        EmbeddedChannel channel = new EmbeddedChannel();
        channel.attr(VotifierSession.KEY).set(new VotifierSession());
        assertEquals(channel.remoteAddress(), VotifierSession.getRemoteAddress(channel));
    }
}
