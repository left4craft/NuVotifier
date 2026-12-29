package com.vexsoftware.votifier.support.forwarding;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.platform.BackendServer;
import com.vexsoftware.votifier.platform.ProxyVotifierPlugin;
import com.vexsoftware.votifier.platform.scheduler.ScheduledVotifierTask;
import com.vexsoftware.votifier.support.forwarding.cache.MemoryVoteCache;
import com.vexsoftware.votifier.support.forwarding.cache.VoteCache;
import com.vexsoftware.votifier.util.LogEscaper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

public abstract class AbstractPluginMessagingForwardingSource implements ForwardingVoteSource {

    public AbstractPluginMessagingForwardingSource(String channel, ServerFilter serverFilter, ProxyVotifierPlugin plugin, VoteCache cache, int dumpRate) {
        this.channel = channel;
        this.plugin = plugin;
        this.cache = cache;
        this.serverFilter = serverFilter;
        this.dumpRate = Math.max(1, dumpRate); // Anything less would never send a vote.
    }

    protected AbstractPluginMessagingForwardingSource(String channel, ProxyVotifierPlugin plugin, VoteCache voteCache, int dumpRate) {
        this(channel, null, plugin, voteCache, dumpRate);
    }

    protected final ProxyVotifierPlugin plugin;
    protected final String channel;
    protected final VoteCache cache;
    protected final ServerFilter serverFilter;
    private final int dumpRate;

    /**
     * Guards the fields below. Held while votes move between the cache and a server, so that halt() finds every vote
     * either delivered or back in the cache.
     */
    private final Object lifecycleLock = new Object();
    private final Set<PendingReplay> pendingReplays = new HashSet<>();
    private boolean halted;

    @Override
    public final void forward(Vote v) {
        synchronized (lifecycleLock) {
            if (halted) {
                plugin.getPluginLogger().error("Vote forwarding was stopped before this vote could be sent, vote lost! " + v);
                return;
            }
            forwardVote(v);
        }
    }

    protected void forwardVote(Vote v) {
        byte[] rawData = v.serialize().toString().getBytes(StandardCharsets.UTF_8);
        for (BackendServer server : plugin.getAllBackendServers()) {
            if (!isAllowed(server.getName())) continue;
            if (!forwardSpecific(server, rawData)) {
                attemptToAddToCache(v, server.getName());
            } else if (plugin.isDebug()) {
                plugin.getPluginLogger().info("Successfully forwarded vote " + v + " to server " + server.getName());
            }
        }
    }

    protected final boolean isAllowed(String server) {
        return serverFilter == null || serverFilter.isAllowed(server);
    }

    protected boolean forwardSpecific(BackendServer connection, Vote vote) {
        byte[] rawData = vote.serialize().toString().getBytes(StandardCharsets.UTF_8);
        return forwardSpecific(connection, rawData);
    }

    protected boolean forwardSpecific(BackendServer connection, Collection<Vote> votes) {
        StringBuilder data = new StringBuilder();
        for (Vote v : votes) {
            data.append(v.serialize().toString());
        }

        return forwardSpecific(connection, data.toString().getBytes(StandardCharsets.UTF_8));
    }

    private boolean forwardSpecific(BackendServer connection, byte[] data) {
        synchronized (lifecycleLock) {
            // Every send ends up here, so neither a stopped source nor an excluded server can slip through.
            return !halted && isAllowed(connection.getName()) && connection.sendPluginMessage(channel, data);
        }
    }

    @Override
    public void halt() {
        synchronized (lifecycleLock) {
            if (halted) return;
            halted = true;

            pendingReplays.forEach(PendingReplay::cancel);
            pendingReplays.clear();
        }

        // Nothing can be sent anymore, so the cache can be handed over to the next source.
        try {
            if (cache instanceof MemoryVoteCache) ((MemoryVoteCache) cache).halt();
        } catch (IOException e) {
            plugin.getPluginLogger().error("Unable to save cached votes, votes will be lost if you restart.", e);
        } finally {
            unregisterListeners();
        }
    }

    /**
     * Removes the listeners this source registered with the proxy. Called once, when the source is halted.
     */
    protected void unregisterListeners() {
    }

    protected void onServerConnect(BackendServer server) {
        synchronized (lifecycleLock) {
            if (halted || cache == null) return;
            // Votes for an excluded server stay cached until they expire or the server is allowed again.
            if (!isAllowed(server.getName())) return;

            final Collection<Vote> cachedVotes = cache.evict(server.getName());
            dumpVotesToServer(cachedVotes, server, "server '" + server + "'", failedVotes -> {
                for (Vote v : failedVotes)
                    cache.addToCache(v, server.getName());
            });
        }
    }

    protected void attemptToAddToCache(Vote v, String server) {
        if (cache != null) {
            cache.addToCache(v, server);
            if (plugin.isDebug())
                plugin.getPluginLogger().info("Added to forwarding cache: " + v + " -> " + server);
        } else if (plugin.isDebug())
            plugin.getPluginLogger().error("Could not immediately send vote to backend, vote lost! " + v + " -> " + server);
    }

    protected void attemptToAddToPlayerCache(Vote v, String player) {
        if (cache != null) {
            cache.addToCachePlayer(v, player);
            if (plugin.isDebug())
                plugin.getPluginLogger().info("Added to forwarding cache: " + v + " -> (player) " + LogEscaper.escape(player));
        } else if (plugin.isDebug())
            plugin.getPluginLogger().error("Could not immediately send vote to backend, vote lost! " + v + " -> (player) " + LogEscaper.escape(player));

    }

    // Calls back with the votes that could not be sent. Only call this with the lifecycle lock held.
    private void dumpVotesToServer(Collection<Vote> cachedVotes, BackendServer target, String identifier, Consumer<Collection<Vote>> cb) {
        dumpVotesToServer(cachedVotes, target, identifier, 0, cb);
    }
    private void dumpVotesToServer(Collection<Vote> cachedVotes, BackendServer target, String identifier, int evictedAlready, Consumer<Collection<Vote>> cb) {
        if (!cachedVotes.isEmpty()) {
            PendingReplay replay = new PendingReplay(identifier, cachedVotes, cb);
            pendingReplays.add(replay);
            replay.task = plugin.getScheduler().delayedOnPool(() -> {
                synchronized (lifecycleLock) {
                    // If it is gone, halt() has put these votes back in the cache already.
                    if (!pendingReplays.remove(replay)) return;

                    int evicted = 0;
                    Iterator<Vote> vi = cachedVotes.iterator();
                    Collection<Vote> chunk = new ArrayList<>();
                    while (vi.hasNext() && chunk.size() < dumpRate) {
                        chunk.add(vi.next());
                        vi.remove();
                    }

                    if (forwardSpecific(target, chunk)) {
                        evicted += chunk.size();

                        if (evicted >= dumpRate && !cachedVotes.isEmpty()) {
                            // if we evicted everything we could but still need to evict more
                            dumpVotesToServer(cachedVotes, target, identifier, evictedAlready + evicted, cb);
                            return;
                        }
                    } else {
                        // so since our forwarding failed, break like we are done
                        cachedVotes.addAll(chunk);
                    }

                    if (plugin.isDebug()) {
                        plugin.getPluginLogger().info("Successfully evicted " + (evictedAlready + evicted) + " votes to " + identifier + ".");
                        if (!cachedVotes.isEmpty()) {
                            plugin.getPluginLogger().info("Held " + cachedVotes.size() + " votes for " + identifier + ".");
                        }
                    }

                    // cachedVotes contains any votes which have yet to be evicted
                    cb.accept(cachedVotes);
                }
            }, evictedAlready == 0 ? 3 : 1, TimeUnit.SECONDS);
        } else {
            cb.accept(cachedVotes);
        }
    }

    protected void handlePlayerSwitch(BackendServer server, String playerName) {
        synchronized (lifecycleLock) {
            if (halted || cache == null) return;
            String identifier = "player '" + LogEscaper.escape(playerName.toLowerCase(Locale.ROOT)) + "'";
            cancelReplay(identifier); // Votes on their way to the previous server follow the player.
            if (!isAllowed(server.getName())) return;

            final Collection<Vote> cachedVotes = cache.evictPlayer(playerName);
            dumpVotesToServer(cachedVotes, server, identifier, failedVotes -> {
                for (Vote v : failedVotes)
                    cache.addToCachePlayer(v, playerName);
            });
        }
    }

    private void cancelReplay(String identifier) {
        pendingReplays.removeIf(replay -> {
            if (!replay.identifier.equals(identifier)) return false;
            replay.cancel();
            return true;
        });
    }

    /**
     * Votes that left the cache and wait for their turn to be sent.
     */
    private static final class PendingReplay {
        private final String identifier;
        private final Collection<Vote> votes;
        private final Consumer<Collection<Vote>> returnToCache;
        private ScheduledVotifierTask task;

        private PendingReplay(String identifier, Collection<Vote> votes, Consumer<Collection<Vote>> returnToCache) {
            this.identifier = identifier;
            this.votes = votes;
            this.returnToCache = returnToCache;
        }

        private void cancel() {
            if (task != null) task.cancel();
            returnToCache.accept(votes);
        }
    }
}
