package com.vexsoftware.votifier.net;

import com.vexsoftware.votifier.util.TokenUtil;
import io.netty.channel.Channel;
import io.netty.util.AttributeKey;

import java.net.SocketAddress;

public class VotifierSession {
    public static final AttributeKey<VotifierSession> KEY = AttributeKey.valueOf("votifier_session");
    private ProtocolVersion version = ProtocolVersion.UNKNOWN;
    private final String challenge;
    private boolean hasCompletedVote = false;
    private SocketAddress forwardedRemoteAddress;

    public VotifierSession() {
        challenge = TokenUtil.newToken();
    }

    public void setVersion(ProtocolVersion version) {
        if (this.version != ProtocolVersion.UNKNOWN)
            throw new IllegalStateException("Protocol version already switched");

        this.version = version;
    }

    public ProtocolVersion getVersion() {
        return version;
    }

    public String getChallenge() {
        return challenge;
    }

    public void completeVote() {
        if (hasCompletedVote)
            throw new IllegalStateException("Protocol completed vote twice!");

        hasCompletedVote = true;
    }

    public boolean hasCompletedVote() {
        return hasCompletedVote;
    }

    public void setForwardedRemoteAddress(SocketAddress forwardedRemoteAddress) {
        this.forwardedRemoteAddress = forwardedRemoteAddress;
    }

    public SocketAddress getForwardedRemoteAddress() {
        return forwardedRemoteAddress;
    }

    /**
     * Returns the effective remote address of the given channel: the client address advertised
     * by the PROXY protocol header if one was received, otherwise the socket's remote address.
     */
    public static SocketAddress getRemoteAddress(Channel channel) {
        VotifierSession session = channel.attr(KEY).get();
        if (session != null && session.forwardedRemoteAddress != null) {
            return session.forwardedRemoteAddress;
        }
        return channel.remoteAddress();
    }

    public enum ProtocolVersion {
        UNKNOWN("unknown"),
        ONE("protocol v1"),
        TWO("protocol v2"),
        TEST("test");

        public final String humanReadable;
        ProtocolVersion(String hr) {
            this.humanReadable = hr;
        }
    }
}
