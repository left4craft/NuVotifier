package com.vexsoftware.votifier.support.forwarding.cache;

import com.google.gson.JsonObject;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.platform.LoggingAdapter;
import com.vexsoftware.votifier.platform.VotifierPlugin;
import com.vexsoftware.votifier.platform.scheduler.ScheduledVotifierTask;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Created by Joe Hirschfeld on 10/20/2015.
 */
public class MemoryVoteCache implements VoteCache {

    protected final VotifierPlugin plugin;
    private final LoggingAdapter l;
    protected final long voteTTL;

    protected final Map<String, Collection<VoteWithRecordedTimestamp>> voteCache;
    protected final Map<String, Collection<VoteWithRecordedTimestamp>> playerVoteCache;

    protected final ReentrantLock cacheLock = new ReentrantLock();

    private final ScheduledVotifierTask sweepTask;

    public MemoryVoteCache(VotifierPlugin p, long voteTTL) {
        voteCache = new HashMap<>();
        playerVoteCache = new HashMap<>();

        this.plugin = p;
        this.voteTTL = voteTTL;

        this.l = p.getPluginLogger();
        this.sweepTask = p.getScheduler().repeatOnPool(this::sweep, 12, 12, TimeUnit.HOURS);
    }

    @Override
    public Collection<String> getCachedServers() {
        cacheLock.lock();
        try {
            return Collections.unmodifiableCollection(new ArrayList<>(voteCache.keySet()));
        } finally {
            cacheLock.unlock();
        }
    }

    @Override
    public void addToCache(Vote v, String server) {
        if (server == null) throw new NullPointerException();
        cacheLock.lock();
        try {
            voteCache.computeIfAbsent(server, k -> new HashSet<>()).add(withTimestamp(v));
        } finally {
            cacheLock.unlock();
        }
    }

    @Override
    public void addToCachePlayer(Vote v, String player) {
        if (player == null) throw new NullPointerException();
        cacheLock.lock();
        try {
            playerVoteCache.computeIfAbsent(player, k -> new HashSet<>()).add(withTimestamp(v));
        } finally {
            cacheLock.unlock();
        }
    }

    @Override
    public Collection<Vote> evictPlayer(String player) {
        if (player == null) throw new NullPointerException();
        cacheLock.lock();
        try {
            Collection<VoteWithRecordedTimestamp> playerVotes = playerVoteCache.remove(player);
            if (playerVotes != null) {
                return new HashSet<>(playerVotes);
            } else {
                return Collections.emptySet();
            }
        } finally {
            cacheLock.unlock();
        }
    }

    @Override
    public Collection<Vote> evict(String server) {
        if (server == null) throw new NullPointerException();
        cacheLock.lock();
        try {
            Collection<VoteWithRecordedTimestamp> serverVotes = voteCache.remove(server);
            if (serverVotes != null) {
                return new HashSet<>(serverVotes);
            } else {
                return Collections.emptySet();
            }
        } finally {
            cacheLock.unlock();
        }
    }

    /**
     * Moves every vote of a halted cache into this one. Only one of the two may own the votes afterwards, in memory and
     * on disk, or they are sent twice.
     *
     * @param retired The cache this one replaces, or null
     * @return The cache to use. If the votes cannot be moved, this one is halted and the retired one goes on.
     */
    public MemoryVoteCache takeOver(MemoryVoteCache retired) throws IOException {
        if (retired == null) return this;

        copyFrom(retired);
        if (retired.clear()) return this;
        return giveBack(retired);
    }

    protected final MemoryVoteCache giveBack(MemoryVoteCache retired) throws IOException {
        l.error("Unable to move the cached votes to another cache. The previous cache stays in use.");
        cacheLock.lock();
        try {
            retired.voteCache.forEach((server, votes) -> voteCache.computeIfPresent(server, (k, own) -> without(own, votes)));
            retired.playerVoteCache.forEach((player, votes) -> playerVoteCache.computeIfPresent(player, (k, own) -> without(own, votes)));
        } finally {
            cacheLock.unlock();
        }
        try {
            halt();
        } catch (IOException e) {
            l.error("Unable to save cached votes.", e);
        }
        return retired.resume();
    }

    private static Collection<VoteWithRecordedTimestamp> without(Collection<VoteWithRecordedTimestamp> own, Collection<VoteWithRecordedTimestamp> votes) {
        own.removeAll(votes);
        return own.isEmpty() ? null : own;
    }

    /**
     * Continues a halted cache.
     */
    protected MemoryVoteCache resume() throws IOException {
        MemoryVoteCache next = new MemoryVoteCache(plugin, voteTTL);
        next.copyFrom(this);
        return next;
    }

    protected final void copyFrom(MemoryVoteCache other) {
        Map<String, Collection<VoteWithRecordedTimestamp>> servers = new HashMap<>();
        Map<String, Collection<VoteWithRecordedTimestamp>> players = new HashMap<>();
        other.cacheLock.lock();
        try {
            other.voteCache.forEach((server, votes) -> servers.put(server, new HashSet<>(votes)));
            other.playerVoteCache.forEach((player, votes) -> players.put(player, new HashSet<>(votes)));
        } finally {
            other.cacheLock.unlock();
        }

        cacheLock.lock();
        try {
            servers.forEach((server, votes) -> voteCache.computeIfAbsent(server, k -> new HashSet<>()).addAll(votes));
            players.forEach((player, votes) -> playerVoteCache.computeIfAbsent(player, k -> new HashSet<>()).addAll(votes));
        } finally {
            cacheLock.unlock();
        }
        sweep(); // This cache can have a shorter TTL.
    }

    /**
     * Removes all votes.
     *
     * @return false if they are still there
     */
    protected boolean clear() {
        cacheLock.lock();
        try {
            voteCache.clear();
            playerVoteCache.clear();
        } finally {
            cacheLock.unlock();
        }
        return true;
    }

    /**
     * Stops the background work of this cache. The votes stay in it.
     */
    public void halt() throws IOException {
        sweepTask.cancel();
    }

    public void sweep() {
        cacheLock.lock();
        try {
            sweep(voteCache);
            sweep(playerVoteCache);
        } finally {
            cacheLock.unlock();
        }
    }

    private void sweep(Map<String, Collection<VoteWithRecordedTimestamp>> m) {
        for (Map.Entry<String, Collection<VoteWithRecordedTimestamp>> entry : m.entrySet()) {
            Iterator<VoteWithRecordedTimestamp> vi = entry.getValue().iterator();
            while (vi.hasNext()) {
                VoteWithRecordedTimestamp v = vi.next();
                if (hasTimedOut(v)) {
                    l.warn("Purging out of date vote.", v);
                    vi.remove();
                }
            }
        }
    }

    private static VoteWithRecordedTimestamp withTimestamp(Vote v) {
        // A vote that comes back keeps its time. It also tells apart votes that are otherwise the same.
        return v instanceof VoteWithRecordedTimestamp ? (VoteWithRecordedTimestamp) v : new VoteWithRecordedTimestamp(v);
    }

    protected boolean hasTimedOut(VoteWithRecordedTimestamp v) {
        if (voteTTL == -1) return false;

        long daysAsMillis = TimeUnit.DAYS.toMillis(voteTTL);
        return v.recorded + daysAsMillis < System.currentTimeMillis();
    }

    static class VoteWithRecordedTimestamp extends Vote {
        private final long recorded;

        VoteWithRecordedTimestamp(Vote vote) {
            super(vote);
            this.recorded = System.currentTimeMillis();
        }

        VoteWithRecordedTimestamp(JsonObject object) {
            super(object);
            if (object.has("recorded")) {
                this.recorded = object.get("recorded").getAsLong();
            } else {
                // Assign the current time, in the hope that the stale votes will eventually get purged.
                this.recorded = System.currentTimeMillis();
            }
        }

        @Override
        public JsonObject serialize() {
            JsonObject object = super.serialize();
            object.addProperty("recorded", this.recorded);
            return object;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            if (!super.equals(o)) return false;

            VoteWithRecordedTimestamp that = (VoteWithRecordedTimestamp) o;

            return recorded == that.recorded;
        }

        @Override
        public int hashCode() {
            int result = super.hashCode();
            result = 31 * result + (int) (recorded ^ (recorded >>> 32));
            return result;
        }
    }
}
