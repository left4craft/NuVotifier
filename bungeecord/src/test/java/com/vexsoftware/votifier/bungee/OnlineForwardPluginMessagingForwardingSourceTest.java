package com.vexsoftware.votifier.bungee;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ServerInfo;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Collections;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class OnlineForwardPluginMessagingForwardingSourceTest {
    private static final Vote VOTE = new Vote("site", "player", "address", "1");

    @Test
    public void testVoteForEmptyFallbackIsCachedUnderTheRealServerName() {
        ProxyServer proxy = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        ServerInfo hub = mock(ServerInfo.class);
        when(hub.getName()).thenReturn("hub");
        when(proxy.getServers()).thenReturn(Collections.singletonMap("Hub", hub));
        when(proxy.getPlayer(anyString())).thenReturn(null);
        NuVotifier plugin = mock(NuVotifier.class);
        when(plugin.getChannelGuard()).thenReturn(new ForwardingChannelGuard());

        VoteCache cache = mock(VoteCache.class);
        try (MockedStatic<ProxyServer> proxyStatic = mockStatic(ProxyServer.class)) {
            proxyStatic.when(ProxyServer::getInstance).thenReturn(proxy);
            new OnlineForwardPluginMessagingForwardingSource("nuvotifier:votes", plugin,
                    new ServerFilter(Collections.emptySet(), false), cache, "Hub", 5).forward(VOTE);
        }
        verify(cache).addToCache(VOTE, "hub");
    }
}
