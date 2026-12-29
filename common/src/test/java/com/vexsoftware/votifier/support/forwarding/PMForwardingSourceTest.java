package com.vexsoftware.votifier.support.forwarding;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.platform.BackendServer;
import com.vexsoftware.votifier.platform.LoggingAdapter;
import com.vexsoftware.votifier.platform.ProxyVotifierPlugin;
import com.vexsoftware.votifier.support.forwarding.cache.FileVoteCache;
import com.vexsoftware.votifier.support.forwarding.cache.MemoryVoteCache;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class PMForwardingSourceTest {
    private static final Vote VOTE = new Vote("site", "player", "address", "1");

    private final ManualScheduler scheduler = new ManualScheduler();
    private final ProxyVotifierPlugin plugin = mock(ProxyVotifierPlugin.class);
    private final TestServer lobby = new TestServer("lobby");
    private final TestServer survival = new TestServer("survival");

    @TempDir
    Path dir;

    @BeforeEach
    public void setUp() {
        when(plugin.getScheduler()).thenReturn(scheduler);
        when(plugin.getPluginLogger()).thenReturn(mock(LoggingAdapter.class));
        when(plugin.getAllBackendServers()).thenReturn(Arrays.asList(lobby, survival));
    }

    private FileVoteCache fileCache() throws IOException {
        return new FileVoteCache(plugin, new File(dir.toFile(), "votes.json"), -1);
    }

    private TestSource source(VoteCache cache, String... excluded) {
        return new TestSource(new ServerFilter(Arrays.asList(excluded), false), plugin, cache, 5);
    }

    private TestSource sourceWithDumpRate(VoteCache cache, int dumpRate) {
        return new TestSource(new ServerFilter(Collections.emptySet(), false), plugin, cache, dumpRate);
    }

    private MemoryVoteCache cacheWithLobbyVotes(int count) {
        MemoryVoteCache cache = new MemoryVoteCache(plugin, -1);
        for (int i = 0; i < count; i++) cache.addToCache(new Vote("site" + i, "player", "address", "1"), "lobby");
        return cache;
    }

    private static List<String> services(Collection<?> votes) {
        List<String> services = new ArrayList<>();
        for (Object vote : votes) {
            Matcher m = Pattern.compile("site\\d+").matcher(vote.toString());
            while (m.find()) services.add(m.group());
        }
        Collections.sort(services);
        return services;
    }

    @Test
    public void testDeliversCachedVotesOnConnect() {
        lobby.online = false;
        TestSource source = source(new MemoryVoteCache(plugin, -1));
        source.forward(VOTE);
        assertEquals(1, survival.received.size());
        assertEquals(0, lobby.received.size());

        lobby.online = true;
        source.onServerConnect(lobby);
        scheduler.runDelayed();
        assertEquals(1, lobby.received.size());
    }

    @Test
    public void testReplayKeepsVotesOfExcludedServer() {
        MemoryVoteCache cache = new MemoryVoteCache(plugin, -1);
        cache.addToCache(VOTE, "lobby");

        TestSource source = source(cache, "lobby");
        source.onServerConnect(lobby);
        scheduler.runDelayed();

        assertEquals(0, lobby.received.size());
        assertEquals(1, cache.evict("lobby").size());
    }

    @Test
    public void testNoSendReachesExcludedServer() {
        TestSource source = source(null, "lobby");
        assertFalse(source.forwardSpecific(lobby, VOTE));
        assertFalse(source.forwardSpecific(lobby, Collections.singleton(VOTE)));
        assertTrue(source.forwardSpecific(survival, VOTE));
        assertEquals(0, lobby.received.size());
    }

    @Test
    public void testReloadDeliversCachedVotesOnce() throws IOException {
        FileVoteCache oldCache = fileCache();
        oldCache.addToCache(VOTE, "lobby");
        oldCache.addToCachePlayer(VOTE, "player");
        TestSource retired = source(oldCache);
        retired.halt();

        TestSource current = source(fileCache());
        for (TestSource source : Arrays.asList(retired, current)) {
            source.onServerConnect(lobby);
            source.handlePlayerSwitch(survival, "player");
        }
        scheduler.runDelayed();

        assertEquals(1, lobby.received.size());
        assertEquals(1, survival.received.size());
    }

    @Test
    public void testReloadKeepsVotesThatWereAboutToBeSent() throws IOException {
        FileVoteCache oldCache = fileCache();
        oldCache.addToCache(VOTE, "lobby");
        oldCache.addToCachePlayer(VOTE, "player");
        TestSource retired = source(oldCache);

        // The replay has started, so the votes are in neither the cache nor the file.
        retired.onServerConnect(lobby);
        retired.handlePlayerSwitch(survival, "player");
        retired.halt();
        assertEquals(1, retired.unregistered);
        scheduler.runDelayed();
        assertEquals(0, lobby.received.size());

        TestSource current = source(fileCache());
        current.onServerConnect(lobby);
        current.handlePlayerSwitch(survival, "player");
        scheduler.runDelayed();

        assertEquals(1, lobby.received.size());
        assertEquals(1, survival.received.size());
    }

    @Test
    public void testReturnedVotesDoNotMerge() throws Exception {
        MemoryVoteCache cache = new MemoryVoteCache(plugin, -1);
        cache.addToCache(VOTE, "lobby");
        Thread.sleep(5);
        cache.addToCache(VOTE, "lobby");

        TestSource source = source(cache);
        source.onServerConnect(lobby);
        source.halt();
        assertEquals(2, cache.evict("lobby").size());
    }

    @Test
    public void testVotesFollowAPlayerWhoSwitchesServers() {
        MemoryVoteCache cache = new MemoryVoteCache(plugin, -1);
        for (int i = 0; i < 7; i++) cache.addToCachePlayer(new Vote("site", "player", "address", "" + i), "player");

        TestSource source = source(cache, "limbo");
        source.handlePlayerSwitch(lobby, "player");
        scheduler.runNextDelayed();
        assertEquals(5, countVotes(lobby));

        // On an excluded server they wait again.
        source.handlePlayerSwitch(new TestServer("limbo"), "player");
        scheduler.runDelayed();
        assertEquals(5, countVotes(lobby));

        source.handlePlayerSwitch(survival, "player");
        scheduler.runDelayed();
        assertEquals(2, countVotes(survival));
    }

    private static int countVotes(TestServer server) {
        return server.received.stream().mapToInt(message -> message.split("serviceName", -1).length - 1).sum();
    }

    @Test
    public void testDifferentFilesBehindASymlink() throws IOException {
        // link/../votes.json is next to the target of the link, not next to the link.
        Path outside = Files.createDirectories(dir.resolve("outside/nested"));
        Files.createSymbolicLink(dir.resolve("link"), outside);
        File linkedFile = new File(dir.toFile(), "link/../votes.json");
        FileVoteCache linked = new FileVoteCache(plugin, linkedFile, -1);
        linked.addToCache(VOTE, "survival");
        linked.halt();

        FileVoteCache oldCache = fileCache();
        oldCache.addToCache(VOTE, "lobby");
        oldCache.halt();

        MemoryVoteCache used = new FileVoteCache(plugin, linkedFile, -1, oldCache).takeOver(oldCache);
        assertEquals(1, used.evict("lobby").size());
        assertEquals(1, used.evict("survival").size());
    }

    @Test
    public void testHaltedSourceSendsNothing() {
        TestSource source = source(new MemoryVoteCache(plugin, -1));
        source.halt();
        source.halt();
        source.forward(VOTE);
        assertFalse(source.forwardSpecific(lobby, VOTE));

        assertEquals(1, source.unregistered);
        assertEquals(0, lobby.received.size());
    }

    @Test
    public void testHaltedFileCacheLeavesTheFileAlone() throws IOException {
        FileVoteCache cache = fileCache();
        cache.halt();
        cache.addToCache(VOTE, "lobby");
        scheduler.runRepeating();

        assertEquals(0, fileCache().evict("lobby").size());
    }

    @Test
    public void testVotesFollowToAnotherCacheFile() throws IOException {
        FileVoteCache oldCache = fileCache();
        oldCache.addToCache(VOTE, "lobby");
        oldCache.halt();

        File otherFile = new File(dir.toFile(), "other.json");
        new FileVoteCache(plugin, otherFile, -1, oldCache).takeOver(oldCache);

        // Both files are up to date right away, so a crash neither loses the vote nor brings it back twice.
        assertEquals(0, fileCache().evict("lobby").size());
        assertEquals(1, new FileVoteCache(plugin, otherFile, -1).evict("lobby").size());
    }

    @Test
    public void testPreviousCacheStaysIfTheNewFileCannotBeSaved() throws IOException {
        FileVoteCache oldCache = fileCache();
        oldCache.addToCache(VOTE, "lobby");
        oldCache.halt();

        File missingDir = new File(dir.toFile(), "missing/votes.json");
        MemoryVoteCache used = new FileVoteCache(plugin, missingDir, -1, oldCache).takeOver(oldCache);
        assertEquals(1, used.evict("lobby").size());

        // Delivered, so it must not come back from the first file.
        used.halt();
        assertEquals(0, fileCache().evict("lobby").size());
    }

    @Test
    public void testPreviousCacheStaysIfItsFileCannotBeEmptied() throws IOException {
        File otherFile = new File(dir.toFile(), "other.json");
        for (boolean toMemory : new boolean[]{true, false}) {
            FileVoteCache oldCache = fileCache();
            oldCache.addToCache(VOTE, "lobby");
            oldCache.halt();

            // A directory in place of the file makes writing fail.
            Path file = dir.resolve("votes.json");
            Path aside = Files.move(file, dir.resolve("aside.json"));
            Files.createDirectory(file);
            MemoryVoteCache newCache = toMemory ? new MemoryVoteCache(plugin, -1) : new FileVoteCache(plugin, otherFile, -1, oldCache);
            MemoryVoteCache used = newCache.takeOver(oldCache);
            Files.delete(file);
            Files.move(aside, file);

            assertEquals(0, newCache.evict("lobby").size());
            assertEquals(1, used.evict("lobby").size());
            used.halt();
            assertEquals(0, fileCache().evict("lobby").size());
        }
        assertEquals(0, new FileVoteCache(plugin, otherFile, -1).evict("lobby").size());
    }

    @Test
    public void testShorterCacheTimeAppliesToVotesTakenOver() throws IOException {
        long twoDaysAgo = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2);
        Files.write(dir.resolve("votes.json"), ("{\"version\":2,\"players\":{},\"servers\":{\"lobby\":[{\"serviceName\":\"site\","
                + "\"username\":\"player\",\"address\":\"address\",\"timestamp\":\"1\",\"recorded\":" + twoDaysAgo + "}]}}").getBytes(StandardCharsets.UTF_8));
        FileVoteCache oldCache = fileCache();
        oldCache.addToCache(VOTE, "lobby");
        oldCache.halt();

        FileVoteCache sameFile = new FileVoteCache(plugin, new File(dir.toFile(), "votes.json"), 1, oldCache);
        assertEquals(1, sameFile.evict("lobby").size());
        MemoryVoteCache memory = new MemoryVoteCache(plugin, 1);
        memory.takeOver(oldCache);
        assertEquals(1, memory.evict("lobby").size());
    }

    @Test
    public void testVotesWaitForAReload() {
        ReloadableVoteSource votes = new ReloadableVoteSource();
        ForwardingVoteSource first = mock(ForwardingVoteSource.class);
        ForwardingVoteSource second = mock(ForwardingVoteSource.class);

        votes.forward(VOTE);
        votes.open(first);
        verify(first).forward(VOTE);

        votes.close();
        verify(first).halt();
        votes.forward(VOTE);
        votes.open(second);
        verify(second).forward(VOTE);
        verifyNoMoreInteractions(first, second);

        votes.close();
        votes.open(null);
        votes.forward(VOTE);
    }

    @Test
    public void testFailedSaveNeitherLosesNorRepeatsVotes() throws IOException {
        Vote delivered = new Vote("other", "player", "address", "1");
        FileVoteCache oldCache = fileCache();
        oldCache.addToCache(delivered, "survival");
        oldCache.save();
        oldCache.evict("survival");
        oldCache.addToCache(VOTE, "lobby");

        // A directory in place of the file makes the save fail. The file from before comes back afterwards.
        Path file = dir.resolve("votes.json");
        Path aside = Files.move(file, dir.resolve("aside.json"));
        Files.createDirectory(file);
        assertThrows(IOException.class, oldCache::halt);
        Files.delete(file);
        Files.move(aside, file);

        // Another spelling of the same file.
        File sameFile = new File(dir.toFile(), "./votes.json");
        FileVoteCache newCache = new FileVoteCache(plugin, sameFile, -1, oldCache);
        newCache.takeOver(oldCache);
        assertEquals(1, newCache.evict("lobby").size());
        assertEquals(0, newCache.evict("survival").size());
    }

    @Test
    public void testDamagedCacheFile() throws IOException {
        String damaged = "{\"version\":2,\"servers\":{},\"players\":{\"x\\nforged\":[{\"serviceName\":";
        Files.write(dir.resolve("votes.json"), damaged.getBytes(StandardCharsets.UTF_8));

        IOException error = assertThrows(IOException.class, this::fileCache);
        assertFalse(error.getCause().getMessage().contains("\n"), error.getCause().getMessage());
        assertEquals(damaged, new String(Files.readAllBytes(dir.resolve("votes.json")), StandardCharsets.UTF_8));
    }

    @Test
    public void testMemoryCacheMovesToTheNextCache() throws IOException {
        MemoryVoteCache oldCache = new MemoryVoteCache(plugin, -1);
        oldCache.addToCache(VOTE, "lobby");
        oldCache.addToCachePlayer(VOTE, "player");

        MemoryVoteCache newCache = new MemoryVoteCache(plugin, -1);
        newCache.addToCache(new Vote("other", "player", "address", "1"), "lobby");
        newCache.takeOver(oldCache);

        assertEquals(2, newCache.evict("lobby").size());
        assertEquals(1, newCache.evictPlayer("player").size());
    }

    @Test
    public void testPlayerNameCaseDoesNotMatter() {
        Locale before = Locale.getDefault();
        Locale.setDefault(new Locale("tr")); // Lower case of I is not i here.
        try {
            MemoryVoteCache cache = new MemoryVoteCache(plugin, -1);
            cache.addToCachePlayer(new Vote("site", "IRONMAN", "address", "1"), "IRONMAN");
            source(cache).handlePlayerSwitch(lobby, "ironMan");
            scheduler.runDelayed();

            assertEquals(1, lobby.received.size());
            assertTrue(lobby.received.get(0).contains("\"IRONMAN\""), lobby.received.get(0));
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    public void testSpellingsInTheCacheFileMerge() throws IOException {
        String vote = "[{\"serviceName\":\"site%d\",\"username\":\"%s\",\"address\":\"a\",\"timestamp\":\"1\",\"recorded\":1}]";
        String votes = "{\"Steve\":" + String.format(vote, 1, "Steve") + ",\"STEVE\":" + String.format(vote, 2, "STEVE") + "}";
        Files.write(dir.resolve("votes.json"),
                ("{\"version\":2,\"players\":" + votes + ",\"servers\":" + votes + "}").getBytes(StandardCharsets.UTF_8));

        fileCache().save();
        FileVoteCache cache = fileCache();
        assertEquals(Arrays.asList("site1", "site2"), services(cache.evictPlayer("steve")));
        assertEquals(Arrays.asList("site1", "site2"), services(cache.evict("steve")));
    }

    @Test
    public void testExpiredVotesLeaveNoServerInTheFile() throws Exception {
        FileVoteCache cache = new FileVoteCache(plugin, new File(dir.toFile(), "votes.json"), 0);
        cache.addToCache(VOTE, "lobby");
        Thread.sleep(5);
        cache.save();
        assertFalse(new String(Files.readAllBytes(dir.resolve("votes.json")), StandardCharsets.UTF_8).contains("lobby"));
    }

    @Test
    public void testDumpRateLimitsVotesPerMessage() {
        TestSource source = sourceWithDumpRate(cacheWithLobbyVotes(5), 2);
        source.onServerConnect(lobby);

        scheduler.runNextDelayed();
        assertEquals(2, services(lobby.received).size());
        scheduler.runDelayed();
        assertEquals(3, lobby.received.size());
        assertEquals(Arrays.asList("site0", "site1", "site2", "site3", "site4"), services(lobby.received));
    }

    @Test
    public void testDumpRateBelowOneStillDelivers() {
        for (int dumpRate : new int[]{0, -1}) {
            lobby.received.clear();
            sourceWithDumpRate(cacheWithLobbyVotes(2), dumpRate).onServerConnect(lobby);
            scheduler.runNextDelayed();
            scheduler.runNextDelayed();
            assertEquals(Arrays.asList("site0", "site1"), services(lobby.received));
        }
    }

    @Test
    public void testUnsentVotesReturnToTheCacheBetweenSteps() {
        for (boolean halt : new boolean[]{true, false}) {
            lobby.received.clear();
            lobby.online = true;
            MemoryVoteCache cache = cacheWithLobbyVotes(5);
            TestSource source = sourceWithDumpRate(cache, 2);
            source.onServerConnect(lobby);
            scheduler.runNextDelayed();

            // Either the source stops or the server becomes empty after the first step.
            if (halt) source.halt();
            else lobby.online = false;
            scheduler.runDelayed();

            List<String> all = services(lobby.received);
            assertEquals(2, all.size());
            all.addAll(services(cache.evict("lobby")));
            Collections.sort(all);
            assertEquals(Arrays.asList("site0", "site1", "site2", "site3", "site4"), all);
        }
    }

    private static class TestSource extends AbstractPluginMessagingForwardingSource {
        private int unregistered;

        private TestSource(ServerFilter filter, ProxyVotifierPlugin plugin, VoteCache cache, int dumpRate) {
            super("channel", filter, plugin, cache, dumpRate);
        }

        @Override
        protected void unregisterListeners() {
            unregistered++;
        }
    }

    private static class TestServer implements BackendServer {
        private final String name;
        private final List<String> received = new ArrayList<>();
        private boolean online = true;

        private TestServer(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public boolean sendPluginMessage(String channel, byte[] data) {
            if (online) received.add(new String(data, StandardCharsets.UTF_8));
            return online;
        }
    }
}
