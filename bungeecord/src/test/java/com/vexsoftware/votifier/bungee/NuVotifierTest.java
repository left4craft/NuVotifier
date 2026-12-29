package com.vexsoftware.votifier.bungee;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.net.VotifierServerBootstrap;
import com.vexsoftware.votifier.net.VotifierSession;
import com.vexsoftware.votifier.support.forwarding.ReloadableVoteSource;
import com.vexsoftware.votifier.support.forwarding.ServerFilter;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;
import com.vexsoftware.votifier.util.KeyCreator;
import net.md_5.bungee.api.ProxyServer;
import net.md_5.bungee.api.config.ServerInfo;
import net.md_5.bungee.api.connection.Connection;
import net.md_5.bungee.api.event.PluginMessageEvent;
import net.md_5.bungee.api.event.ServerConnectedEvent;
import net.md_5.bungee.event.EventBus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Key;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

public class NuVotifierTest {
    private static final Vote VOTE = new Vote("site", "player", "address", "1");

    private final ProxyServer proxy = mock(ProxyServer.class, RETURNS_DEEP_STUBS);
    private final ForwardingChannelGuard guard = new ForwardingChannelGuard();
    private MockedStatic<ProxyServer> proxyStatic;
    private MockedConstruction<VotifierServerBootstrap> bootstraps;
    private NuVotifier plugin;

    @TempDir
    Path dir;

    @BeforeEach
    public void setUp() throws Exception {
        proxyStatic = mockStatic(ProxyServer.class);
        proxyStatic.when(ProxyServer::getInstance).thenReturn(proxy);
        bootstraps = mockConstruction(VotifierServerBootstrap.class);
        when(proxy.getScheduler().runAsync(any(), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        });

        // Only the proxy itself can construct a plugin.
        plugin = mock(NuVotifier.class, CALLS_REAL_METHODS);
        doReturn(dir.toFile()).when(plugin).getDataFolder();
        doReturn(mock(Logger.class)).when(plugin).getLogger();
        doReturn(proxy).when(plugin).getProxy();
        setField("channelGuard", guard);
        setField("voteSource", new ReloadableVoteSource());
    }

    /** Mocks skip the initializers of fields. */
    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field field = NuVotifier.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }

    @AfterEach
    public void tearDown() {
        bootstraps.close();
        proxyStatic.close();
    }

    private void load(String tokens) throws IOException {
        Files.writeString(dir.resolve("config.yml"),
                "host: 127.0.0.1\nport: 0\ntokens: " + tokens + "\nforwarding:\n  method: none\n");
        assertTrue(plugin.reload());
    }

    @Test
    public void testRemovedTokensStopWorkingOnReload() throws IOException {
        load("{default: a, site: b, old: c}");
        assertEquals(Set.of("default", "site", "old"), plugin.getTokens().keySet());

        load("{site: b}");
        assertEquals(Set.of("site"), plugin.getTokens().keySet());
    }

    @Test
    public void testTokenNamesWithDots() throws IOException {
        Logger logger = mock(Logger.class);
        doReturn(logger).when(plugin).getLogger();

        load("{default: a, minecraft-server-list.com: b, www.site.org: 123, list.net: [SECRET]}");
        assertEquals(Map.of("default", KeyCreator.createKeyFrom("a"),
                "minecraft-server-list.com", KeyCreator.createKeyFrom("b"),
                "www.site.org", KeyCreator.createKeyFrom("123")), plugin.getTokens());
        verify(logger).warning(contains("list.net"));
        assertFalse(mockingDetails(logger).getInvocations().toString().contains("SECRET"));
    }

    @Test
    public void testUnreadableConfigIsNotQuoted() throws IOException {
        Files.writeString(dir.resolve("config.yml"), "tokens:\n  default: SECRET: x\n");
        // BungeeCord logs what the start throws, reload() what loading throws.
        Exception onStart = assertThrows(RuntimeException.class, plugin::onEnable);
        assertEquals("Unable to read config.yml, see line 2, column 18.", onStart.getMessage());
        assertNull(onStart.getCause());

        Logger logger = mock(Logger.class);
        doReturn(logger).when(plugin).getLogger();
        assertFalse(plugin.reload());
        ArgumentCaptor<Throwable> onReload = ArgumentCaptor.forClass(Throwable.class);
        verify(logger).log(any(), anyString(), onReload.capture());
        assertEquals(onStart.getMessage(), onReload.getValue().getMessage());
        assertNull(onReload.getValue().getCause());
    }

    @Test
    public void testFailedFirstStartLeavesNoOpenPort() throws IOException {
        writeForwarding("memory");
        doThrow(new IllegalStateException()).when(proxy.getPluginManager())
                .registerListener(any(), any(OnlineForwardPluginMessagingForwardingSource.class));

        assertThrows(RuntimeException.class, plugin::onEnable);
        verify(bootstraps.constructed().get(0)).shutdown();
    }

    @Test
    public void testFirstStart() throws IOException {
        Logger logger = mock(Logger.class);
        doReturn(logger).when(plugin).getLogger();
        plugin.onEnable();

        verify(proxy.getPluginManager()).registerListener(plugin, guard);
        assertNotLogged(logger);
    }

    @Test
    public void testMissingTokenIsGenerated() throws IOException {
        Logger logger = mock(Logger.class);
        doReturn(logger).when(plugin).getLogger();
        Files.writeString(dir.resolve("config.yml"), "port: 0\n");
        assertTrue(plugin.reload());

        assertEquals(Set.of("default"), plugin.getTokens().keySet());
        assertNotLogged(logger);
        Map<String, Key> tokens = plugin.getTokens();
        assertTrue(plugin.reload());
        assertEquals(tokens, plugin.getTokens());
    }

    private void assertNotLogged(Logger logger) throws IOException {
        String token = Files.readAllLines(dir.resolve("config.yml")).stream()
                .filter(line -> line.startsWith("  default: "))
                .map(line -> line.substring("  default: ".length()))
                .findFirst().orElseThrow();
        assertTrue(token.length() > 20);
        assertFalse(mockingDetails(logger).getInvocations().toString().contains(token));
    }

    @Test
    public void testCachedVotesSurviveReloads() throws IOException {
        when(proxy.getPlayer(anyString())).thenReturn(null);
        when(proxy.getServers()).thenReturn(Collections.emptyMap());
        when(proxy.getPluginManager().callEvent(any())).thenAnswer(call -> call.getArgument(0));

        writeForwarding("memory");
        plugin.onEnable();
        plugin.onVoteReceived(VOTE, VotifierSession.ProtocolVersion.TWO, "localhost");

        writeForwarding("file");
        assertTrue(plugin.reload());
        assertTrue(Files.readString(dir.resolve("votes.json")).contains("\"player\""));
        writeForwarding("memory");
        assertTrue(plugin.reload());
        assertFalse(Files.readString(dir.resolve("votes.json")).contains("\"player\""));

        verify(proxy.getPluginManager(), times(2)).unregisterListener(any(OnlineForwardPluginMessagingForwardingSource.class));
    }

    private void writeForwarding(String cache) throws IOException {
        Files.writeString(dir.resolve("config.yml"), "tokens: {default: a}\nforwarding:\n  method: pluginMessaging\n"
                + "  pluginMessaging:\n    onlySendToJoinedServer: true\n    cache: " + cache
                + "\n    file: {name: votes.json, cacheTime: -1}\n");
    }

    @Test
    public void testExcludedFallbackServerGetsNoVotes() {
        ServerInfo hub = mock(ServerInfo.class);
        when(hub.getName()).thenReturn("Hub");
        when(hub.sendData(anyString(), any(), anyBoolean())).thenReturn(true);
        when(proxy.getServers()).thenReturn(Collections.singletonMap("Hub", hub));
        when(proxy.getPlayer(anyString())).thenReturn(null);

        VoteCache cache = mock(VoteCache.class);
        new OnlineForwardPluginMessagingForwardingSource("nuvotifier:votes", plugin,
                new ServerFilter(Collections.singleton("Hub"), false), cache, "Hub", 5).forward(VOTE);
        verify(hub, never()).sendData(anyString(), any(), anyBoolean());
        verify(cache).addToCachePlayer(VOTE, "player");

        new OnlineForwardPluginMessagingForwardingSource("nuvotifier:votes", plugin,
                new ServerFilter(Collections.emptySet(), false), cache, "Hub", 5).forward(VOTE);
        verify(hub).sendData(anyString(), any(), anyBoolean());
    }

    @Test
    public void testHaltedSourceKeepsTheChannelBlocked() {
        PluginMessagingForwardingSource source = new PluginMessagingForwardingSource("nuvotifier:votes",
                new ServerFilter(Collections.emptySet(), false), plugin, null, 5);
        source.halt();
        verify(proxy.getPluginManager()).unregisterListener(source);

        assertTrue(pluginMessage("nuvotifier:votes").isCancelled());
        assertFalse(pluginMessage("other:channel").isCancelled());
    }

    @Test
    public void testBroadcastDeliversVotesWaitingForAPlayer() {
        ServerConnectedEvent event = mock(ServerConnectedEvent.class, RETURNS_DEEP_STUBS);
        when(event.getServer().getInfo().getName()).thenReturn("Hub");
        when(event.getPlayer().getName()).thenReturn("player");

        VoteCache cache = mock(VoteCache.class);
        new PluginMessagingForwardingSource("nuvotifier:votes", new ServerFilter(Collections.emptySet(), false), plugin, cache, 5)
                .onServerConnected(event);
        verify(cache).evictPlayer("player");
    }

    @Test
    public void testChannelIsBlockedEvenIfLoadingFails() throws IOException {
        // An empty token fails the load.
        Files.writeString(dir.resolve("config.yml"), "tokens: {site: ''}\nforwarding:\n  method: pluginMessaging\n"
                + "  pluginMessaging:\n    channel: nuvotifier:votes\n");
        assertFalse(plugin.reload());
        assertTrue(pluginMessage("nuvotifier:votes").isCancelled());
    }

    private PluginMessageEvent pluginMessage(String channel) {
        PluginMessageEvent event = new PluginMessageEvent(mock(Connection.class), mock(Connection.class), channel, new byte[0]);
        // The real event bus, because it can only call public classes.
        EventBus bus = new EventBus();
        bus.register(guard);
        bus.post(event);
        return event;
    }
}
