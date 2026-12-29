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
        // The proxies ignore case in server names, so votes under another spelling belong to the same server.
        voteCache = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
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
            playerVoteCache.computeIfAbsent(playerKey(player), k -> new HashSet<>()).add(withTimestamp(v));
        } finally {
            cacheLock.unlock();
        }
    }

    @Override
    public Collection<Vote> evictPlayer(String player) {
        if (player == null) throw new NullPointerException();
        cacheLock.lock();
        try {
            Collection<VoteWithRecordedTimestamp> playerVotes = playerVoteCache.remove(playerKey(player));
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
     * Moves every vote of a halted cache into this one. At any time only one of the two has the votes on disk, or they
     * could be sent twice.
     *
     * @param retired The cache this one replaces, or null
     * @return The cache to use. If the votes cannot be moved, this one is halted and the retired one goes on.
     */
    public MemoryVoteCache takeOver(MemoryVoteCache retired) {
        if (retired == null) return this;
        if (!retired.release()) return keep(retired);

        copyFrom(retired);
        return this;
    }

    protected final MemoryVoteCache keep(MemoryVoteCache retired) {
        l.error("Unable to move the cached votes to another cache. The previous cache stays in use.");
        try {
            halt();
        } catch (IOException e) {
            l.error("Unable to save cached votes.", e);
        }
        return retired.resume();
    }

    /**
     * Continues this halted cache with the votes it has in memory.
     */
    protected MemoryVoteCache resume() {
        MemoryVoteCache next = new MemoryVoteCache(plugin, voteTTL);
        next.copyFrom(this);
        return next;
    }

    /**
     * Removes the votes of this halted cache from where they would be read again. They stay in memory.
     *
     * @return false if they are still there
     */
    protected boolean release() {
        return true;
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

    // Voting sites pass on the name as typed, so its case can differ from the real name.
    protected static String playerKey(String player) {
        return player.toLowerCase(Locale.ROOT);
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
