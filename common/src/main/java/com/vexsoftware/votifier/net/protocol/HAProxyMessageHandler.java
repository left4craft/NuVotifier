package com.vexsoftware.votifier.net.protocol;

import com.vexsoftware.votifier.net.VotifierSession;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.handler.codec.haproxy.HAProxyMessage;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;

/**
 * Consumes the PROXY protocol header sent by a fronting proxy or load balancer
 * (such as HAProxy with {@code send-proxy}) and records the advertised client
 * address on the {@link VotifierSession} so it can be used in place of the
 * socket's remote address.
 */
public class HAProxyMessageHandler extends ChannelInboundHandlerAdapter {
    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (!(msg instanceof HAProxyMessage)) {
            super.channelRead(ctx, msg);
            return;
        }

        HAProxyMessage message = (HAProxyMessage) msg;
        try {
            // LOCAL commands (e.g. health checks) carry no source address.
            if (message.sourceAddress() != null) {
                try {
                    InetAddress source = InetAddress.getByName(message.sourceAddress());
                    VotifierSession session = ctx.channel().attr(VotifierSession.KEY).get();
                    session.setForwardedRemoteAddress(new InetSocketAddress(source, message.sourcePort()));
                } catch (UnknownHostException ignored) {
                    // not a valid literal address; keep using the socket's remote address
                }
            }
        } finally {
            message.release();
        }
        ctx.pipeline().remove(this);
    }
}
