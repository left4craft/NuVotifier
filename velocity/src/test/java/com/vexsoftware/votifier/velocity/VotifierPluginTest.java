package com.vexsoftware.votifier.velocity;

import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.ChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerInfo;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.net.VotifierServerBootstrap;
import com.vexsoftware.votifier.net.VotifierSession;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;
import com.vexsoftware.votifier.util.KeyCreator;
import com.vexsoftware.votifier.velocity.event.VotifierEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.slf4j.Logger;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

public class VotifierPluginTest {
    private static final Vote VOTE = new Vote("site", "player", "address", "1");

    private final VotifierPlugin plugin = new VotifierPlugin();
    private MockedConstruction<VotifierServerBootstrap> bootstraps;

    @TempDir
    Path dir;

    @BeforeEach
    public void setUp() {
        bootstraps = mockConstruction(VotifierServerBootstrap.class);
        plugin.logger = mock(Logger.class);
        plugin.configDir = dir;
        plugin.server = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
        when(plugin.server.getBoundAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 25565));
    }

    @AfterEach
    public void tearDown() {
        if (!bootstraps.isClosed()) bootstraps.close();
    }

    private void write(String tokens, String forwarding) throws IOException {
        Files.writeString(dir.resolve("config.toml"),
                "host = \"127.0.0.1\"\nport = 0\n[tokens]\n" + tokens + "\n[forwarding]\n" + forwarding);
    }

    private void load(String tokens, String forwarding) throws IOException {
        write(tokens, forwarding);
        assertTrue(plugin.reload());
    }

    @Test
    public void testRemovedTokensStopWorkingOnReload() throws IOException {
        load("default = \"a\"\nsite = \"b\"\nold = \"c\"", "method = \"none\"");
        assertEquals(Set.of("default", "site", "old"), plugin.getTokens().keySet());

        load("site = \"b\"", "method = \"none\"");
        assertEquals(Set.of("site"), plugin.getTokens().keySet());
    }

    @Test
    public void testTokenNamesWithDots() throws IOException {
        load("default = \"a\"\n\"minecraft-server-list.com\" = \"b\"\n\"www.site.org\" = 123\n\"list.net\" = [\"SECRET\"]", "method = \"none\"");
        assertEquals(Map.of("default", KeyCreator.createKeyFrom("a"),
                "minecraft-server-list.com", KeyCreator.createKeyFrom("b"),
                "www.site.org", KeyCreator.createKeyFrom("123")), plugin.getTokens());
        verify(plugin.logger).warn(contains("list.net"));
        assertFalse(mockingDetails(plugin.logger).getInvocations().toString().contains("SECRET"));
    }

    @Test
    public void testUnreadableConfigIsNotQuoted() throws IOException {
        write("default = SECRET", "method = \"none\"");
        assertFalse(plugin.reload());

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(plugin.logger).error(anyString(), error.capture());
        assertEquals("Unable to read config.toml, see line 4.", error.getValue().getMessage());
        assertNull(error.getValue().getCause());
    }

    @Test
    public void testFailedLoadLeavesNoOpenPort() throws IOException {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }
        write("default = \"a\"", pluginMessaging("memory", "excludedServers = \"hub\""));
        Path config = dir.resolve("config.toml");
        Files.writeString(config, Files.readString(config).replace("port = 0", "port = " + port));

        bootstraps.close();
        plugin.onServerStart(null);
        assertClosed(port);
        assertFalse(plugin.reload());
        assertClosed(port);
    }

    private static void assertClosed(int port) {
        assertThrows(ConnectException.class, () -> new Socket("127.0.0.1", port).close());
    }

    @Test
    public void testGeneratedTokenIsNotLogged() throws IOException {
        assertTrue(plugin.reload());

        String token = Files.readAllLines(dir.resolve("config.toml")).stream()
                .filter(line -> line.startsWith("default = "))
                .map(line -> line.split("\"")[1])
                .findFirst().orElseThrow();
        assertTrue(token.length() > 20);
        assertFalse(mockingDetails(plugin.logger).getInvocations().toString().contains(token));
    }

    @Test
    public void testChannelStaysBlockedWhenForwardingStops() throws IOException {
        load("default = \"a\"", "method = \"pluginMessaging\"\n[forwarding.pluginMessaging]\n"
                + "channel = \"nuvotifier:votes\"\ncache = \"none\"\nonlySendToJoinedServer = false");
        ArgumentCaptor<Object> source = ArgumentCaptor.forClass(Object.class);
        verify(plugin.server.getEventManager()).register(any(), source.capture());

        load("default = \"a\"", "method = \"none\"");
        verify(plugin.server.getEventManager()).unregisterListener(plugin, source.getValue());

        ChannelIdentifier votes = VelocityUtil.getId("nuvotifier:votes");
        assertFalse(pluginMessage(votes).getResult().isAllowed());
        assertTrue(pluginMessage(VelocityUtil.getId("other:channel")).getResult().isAllowed());
    }

    @Test
    public void testChannelIsBlockedEvenIfLoadingFails() throws IOException {
        write("default = \"a\"", pluginMessaging("memory", "excludedServers = \"hub\""));
        assertFalse(plugin.reload());
        assertFalse(pluginMessage(VelocityUtil.getId("nuvotifier:votes")).getResult().isAllowed());
    }

    @Test
    public void testCachedVotesSurviveReloads() throws Exception {
        when(plugin.server.getPlayer(anyString())).thenReturn(Optional.empty());
        write("default = \"a\"", pluginMessaging("memory", ""));
        plugin.onServerStart(null);
        forward();

        // Neither a broken configuration, nor a pause, nor another cache loses the vote.
        write("default = \"a\"", pluginMessaging("file", "excludedServers = \"hub\""));
        assertFalse(plugin.reload());
        load("default = \"a\"", "method = \"none\"");
        load("default = \"a\"", pluginMessaging("file", ""));
        assertTrue(Files.readString(dir.resolve("votes.json")).contains("\"player\""));

        load("default = \"a\"", pluginMessaging("memory", ""));
        assertFalse(Files.readString(dir.resolve("votes.json")).contains("\"player\""));
        load("default = \"a\"", pluginMessaging("file", ""));
        assertTrue(Files.readString(dir.resolve("votes.json")).contains("\"player\""));
    }

    @Test
    public void testUnusedFallbackServerIsNotRead() throws IOException {
        load("default = \"a\"", pluginMessaging("none", "joinedServerFallback = false")
                .replace("onlySendToJoinedServer = true", "onlySendToJoinedServer = false"));
        verify(plugin.server.getEventManager()).register(any(), any(PluginMessagingForwardingSource.class));
    }

    @Test
    public void testVotesWaitUntilForwardingWorksAgain() throws Exception {
        when(plugin.server.getPlayer(anyString())).thenReturn(Optional.empty());
        write("default = \"a\"", pluginMessaging("file", "").replace("nuvotifier:votes", ":"));
        plugin.onServerStart(null);
        verify(bootstraps.constructed().get(0)).shutdown();
        forward();
        assertFalse(plugin.reload());

        write("default = \"a\"", pluginMessaging("file", ""));
        assertTrue(plugin.reload());
        plugin.halt();
        assertTrue(Files.readString(dir.resolve("votes.json")).contains("\"player\""));
    }

    @Test
    public void testOverlappingReloadsLeaveOneSource() throws Exception {
        // Real ports, because closing one takes long enough for a second reload to get in between.
        bootstraps.close();
        write("default = \"a\"", pluginMessaging("memory", ""));
        plugin.onServerStart(null);
        try {
            Thread other = new Thread(plugin::reload);
            other.start();
            plugin.reload();
            other.join();
            verify(plugin.server.getEventManager(), times(3)).register(any(), any());
            verify(plugin.server.getEventManager(), times(2)).unregisterListener(any(), any());
        } finally {
            plugin.halt();
        }
    }

    private static String pluginMessaging(String cache, String extra) {
        return "method = \"pluginMessaging\"\n[forwarding.pluginMessaging]\nchannel = \"nuvotifier:votes\"\n"
                + "cache = \"" + cache + "\"\nonlySendToJoinedServer = true\n" + extra
                + "\n[forwarding.memory-cache]\ncacheTime = -1\n[forwarding.file-cache]\nname = \"votes.json\"\ncacheTime = -1\n";
    }

    /** Sends a vote through the plugin, as if no plugin objected to it. */
    private void forward() {
        when(plugin.server.getEventManager().fire(any(VotifierEvent.class)))
                .thenAnswer(call -> CompletableFuture.completedFuture(call.getArgument(0)));
        plugin.onVoteReceived(VOTE, VotifierSession.ProtocolVersion.TWO, "localhost");
    }

    private PluginMessageEvent pluginMessage(ChannelIdentifier channel) {
        PluginMessageEvent event = new PluginMessageEvent(mock(Player.class),
                mock(com.velocitypowered.api.proxy.ServerConnection.class), channel, new byte[0]);
        plugin.onPluginMessage(event);
        return event;
    }

    @Test
    public void testExcludedFallbackServerGetsNoVotes() {
        RegisteredServer hub = mock(RegisteredServer.class);
        when(hub.getServerInfo()).thenReturn(new ServerInfo("Hub", new InetSocketAddress("127.0.0.1", 1)));
        when(hub.sendPluginMessage(any(), any(byte[].class))).thenReturn(true);
        when(plugin.server.getServer("Hub")).thenReturn(Optional.of(hub));
        when(plugin.server.getPlayer(anyString())).thenReturn(Optional.empty());

        VoteCache cache = mock(VoteCache.class);
        new OnlineForwardPluginMessagingForwardingSource("nuvotifier:votes",
                new ServerFilter(Collections.singleton("Hub"), false), plugin, cache, "Hub", 5).forward(VOTE);
        verify(hub, never()).sendPluginMessage(any(), any(byte[].class));
        verify(cache).addToCachePlayer(VOTE, "player");

        new OnlineForwardPluginMessagingForwardingSource("nuvotifier:votes",
                new ServerFilter(Collections.emptySet(), false), plugin, cache, "Hub", 5).forward(VOTE);
        verify(hub).sendPluginMessage(any(), any(byte[].class));
    }

    @Test
    public void testExcludedServerDoesNotEmptyTheCache() {
        RegisteredServer hub = mock(RegisteredServer.class);
        when(hub.getServerInfo()).thenReturn(new ServerInfo("Hub", new InetSocketAddress("127.0.0.1", 1)));

        VoteCache cache = mock(VoteCache.class);
        Player player = mock(Player.class);
        when(player.getUsername()).thenReturn("player");
        ServerConnectedEvent event = new ServerConnectedEvent(player, hub, null);
        new PluginMessagingForwardingSource("nuvotifier:votes",
                new ServerFilter(Collections.singleton("Hub"), false), plugin, cache, 5).onServerConnected(event);
        verify(cache, never()).evict(any());
    }

    @Test
    public void testBroadcastDeliversVotesWaitingForAPlayer() {
        RegisteredServer hub = mock(RegisteredServer.class);
        when(hub.getServerInfo()).thenReturn(new ServerInfo("Hub", new InetSocketAddress("127.0.0.1", 1)));
        Player player = mock(Player.class);
        when(player.getUsername()).thenReturn("player");

        VoteCache cache = mock(VoteCache.class);
        new PluginMessagingForwardingSource("nuvotifier:votes", new ServerFilter(Collections.emptySet(), false), plugin, cache, 5)
                .onServerConnected(new ServerConnectedEvent(player, hub, null));
        verify(cache).evictPlayer("player");
    }
}
