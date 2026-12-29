package com.vexsoftware.votifier.velocity;

import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class OnlineForwardPluginMessagingForwardingSourceTest {
    private static final Vote VOTE = new Vote("site", "player", "address", "1");

    @Test
    public void testVoteForEmptyFallbackIsCachedUnderTheRealServerName() {
        VotifierPlugin plugin = new VotifierPlugin();
        plugin.logger = mock(Logger.class);
        plugin.server = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        RegisteredServer hub = mock(RegisteredServer.class);
        when(hub.getServerInfo()).thenReturn(new ServerInfo("hub", new InetSocketAddress("127.0.0.1", 1)));
        when(plugin.server.getServer("Hub")).thenReturn(Optional.of(hub));
        when(plugin.server.getPlayer(anyString())).thenReturn(Optional.empty());

        VoteCache cache = mock(VoteCache.class);
        new OnlineForwardPluginMessagingForwardingSource("nuvotifier:votes",
                new ServerFilter(Collections.emptySet(), false), plugin, cache, "Hub", 5).forward(VOTE);
        verify(cache).addToCache(VOTE, "hub");
    }
}
