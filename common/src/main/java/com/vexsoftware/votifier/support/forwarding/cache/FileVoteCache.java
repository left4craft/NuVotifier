package com.vexsoftware.votifier.support.forwarding.cache;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vexsoftware.votifier.platform.LoggingAdapter;
import com.vexsoftware.votifier.platform.VotifierPlugin;
import com.vexsoftware.votifier.platform.scheduler.ScheduledVotifierTask;
import com.vexsoftware.votifier.util.GsonInst;
import com.vexsoftware.votifier.util.LogEscaper;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.*;
import java.util.concurrent.TimeUnit;

public class FileVoteCache extends MemoryVoteCache {

    private final LoggingAdapter l;
    private final File cacheFile;
    private final ScheduledVotifierTask saveTask;
    private final Object saveLock = new Object();
    private boolean halted;
    private final boolean resumed;

    public FileVoteCache(VotifierPlugin plugin, File cacheFile, long voteTTL) throws IOException {
        this(plugin, cacheFile, voteTTL, null);
    }

    /**
     * @param previous The halted cache this one replaces, if any. If it used the same file, this cache goes on with its
     *                 votes instead of reading them back, because the file is outdated if the last save failed.
     */
    public FileVoteCache(final VotifierPlugin plugin, File cacheFile, long voteTTL, MemoryVoteCache previous) throws IOException {
        super(plugin, voteTTL);
        this.cacheFile = cacheFile;
        this.l = plugin.getPluginLogger();

        resumed = usesSameFile(previous);
        try {
            if (resumed) copyFrom(previous);
            else load();
        } catch (IOException | RuntimeException e) {
            super.halt();
            // Parser errors quote player names, which come from the voting site.
            throw new IOException("Unable to read the vote cache " + cacheFile, LogEscaper.escape(e));
        }

        saveTask = plugin.getScheduler().repeatOnPool(() -> {
            try {
                synchronized (saveLock) {
                    // Another cache may own the file by now.
                    if (!halted) save();
                }
            } catch (IOException e) {
                l.error("Unable to save cached votes, votes will be lost if you restart.", e);
            }
        }, 3, 3, TimeUnit.MINUTES);
    }

    private static Set<String> keySet(JsonObject object) {
        Set<String> set = new HashSet<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            set.add(entry.getKey());
        }
        return set;
    }

    private void load() throws IOException {
        // Load the cache from disk
        JsonObject object;
        try (BufferedReader reader = Files.newBufferedReader(cacheFile.toPath(), StandardCharsets.UTF_8)) {
            object = GsonInst.gson.fromJson(reader, JsonObject.class);
            if (object == null) {
                // When the input is not malformed but instead empty, this returns null. Simply assume it is empty.
                object = new JsonObject();
            }
        } catch (NoSuchFileException e) {
            object = new JsonObject();
        }

        boolean resave = false;

        // First, lets figure out if we are converting from a pre2.3.6 cache
        if (!object.has("players") || !object.has("servers") || !object.has("version") || object.size() != 3) {
            JsonObject oldObject = object;
            object = new JsonObject();
            object.add("servers", oldObject);
            object.add("players", new JsonObject());
            object.addProperty("version", 2);
            resave = true;
        }

        if (object.get("version").getAsInt() != 2)
            throw new IllegalStateException("Could not read cache file! Unknown version '" + object.get("version").getAsInt() + "' read.");

        JsonObject players = object.getAsJsonObject("players");
        JsonObject servers = object.getAsJsonObject("servers");

        // Older versions could store the same name in several spellings.
        for (String player : keySet(players)) {
            playerVoteCache.computeIfAbsent(playerKey(player), k -> new HashSet<>()).addAll(readVotes(players.getAsJsonArray(player)));
        }

        for (String server : keySet(servers)) {
            voteCache.computeIfAbsent(server, k -> new HashSet<>()).addAll(readVotes(servers.getAsJsonArray(server)));
        }

        if (resave) {
            File replacementFile;
            for (int i = 0; ; i++) {
                replacementFile = new File(cacheFile.getParentFile(), cacheFile.getName() + ".bak." + i);
                if (!replacementFile.exists())
                    break;
            }

            if (!cacheFile.renameTo(replacementFile)) {
                l.error("Backup movement failed! Will not save.");
                return;
            }

            l.warn("Saving new vote cache format to file - backup moved to " + replacementFile.getAbsolutePath());
            save();
        }
    }

    private Collection<VoteWithRecordedTimestamp> readVotes(JsonArray voteArray) {
        Collection<VoteWithRecordedTimestamp> votes = new HashSet<>(voteArray.size());
        for (int i = 0; i < voteArray.size(); i++) {
            JsonObject voteObject = voteArray.get(i).getAsJsonObject();
            VoteWithRecordedTimestamp v = new VoteWithRecordedTimestamp(voteObject);
            if (hasTimedOut(v))
                l.warn("Purging out of date vote.", v);
            else
                votes.add(v);
        }
        return votes;
    }

    public void save() throws IOException {
        write(playerVoteCache, voteCache);
    }

    private void write(Map<String, Collection<VoteWithRecordedTimestamp>> players,
                       Map<String, Collection<VoteWithRecordedTimestamp>> servers) throws IOException {
        JsonObject votesObject = new JsonObject();

        cacheLock.lock();
        try {
            votesObject.addProperty("version", 2);
            votesObject.add("players", serializeMap(players));
            votesObject.add("servers", serializeMap(servers));
        } finally {
            cacheLock.unlock();
        }

        // Gson would wrap an IOException from the writer into an unchecked exception.
        String json = GsonInst.gson.toJson(votesObject);
        try (BufferedWriter writer = Files.newBufferedWriter(cacheFile.toPath(), StandardCharsets.UTF_8)) {
            writer.write(json);
        }
    }

    public JsonObject serializeMap(Map<String, Collection<VoteWithRecordedTimestamp>> map) {
        JsonObject o = new JsonObject();

        Iterator<Map.Entry<String, Collection<VoteWithRecordedTimestamp>>> entryItr = map.entrySet().iterator();
        while (entryItr.hasNext()) {
            Map.Entry<String, Collection<VoteWithRecordedTimestamp>> entry = entryItr.next();
            JsonArray array = new JsonArray();
            Iterator<VoteWithRecordedTimestamp> voteItr = entry.getValue().iterator();
            while (voteItr.hasNext()) {
                VoteWithRecordedTimestamp vote = voteItr.next();

                // if the vote is no longer valid, notify and remove
                if (hasTimedOut(vote)) {
                    l.warn("Purging out of date vote.", vote);
                    voteItr.remove();
                } else {
                    array.add(vote.serialize());
                }

            }

            // if, during our iteration, we TTL invalidated all of the votes
            if (entry.getValue().isEmpty())
                entryItr.remove();
            else
                o.add(entry.getKey(), array);
        }
        return o;
    }


    @Override
    public void halt() throws IOException {
        super.halt();
        saveTask.cancel();
        synchronized (saveLock) {
            halted = true;
            save();
        }
    }

    @Override
    public MemoryVoteCache takeOver(MemoryVoteCache retired) {
        if (resumed) return this; // The constructor has copied the votes, and the file belongs to this cache now.
        // Find out if this file can be written while the other one still has the votes.
        if (retired instanceof FileVoteCache && !trySave()) return keep(retired);

        MemoryVoteCache used = super.takeOver(retired);
        if (used == this) trySave();
        return used;
    }

    @Override
    protected FileVoteCache resume() {
        try {
            return new FileVoteCache(plugin, cacheFile, voteTTL, this);
        } catch (IOException e) {
            throw new UncheckedIOException(e); // Does not happen, because it reads nothing from the file.
        }
    }

    @Override
    protected boolean release() {
        try {
            synchronized (saveLock) {
                write(new HashMap<>(), new HashMap<>());
            }
            return true;
        } catch (IOException e) {
            l.error("Unable to remove cached votes from " + cacheFile, e);
            return false;
        }
    }

    private boolean usesSameFile(MemoryVoteCache other) {
        if (!(other instanceof FileVoteCache)) return false;
        File otherFile = ((FileVoteCache) other).cacheFile;
        if (cacheFile.equals(otherFile)) return true;
        try {
            if (cacheFile.exists() && otherFile.exists()) return Files.isSameFile(cacheFile.toPath(), otherFile.toPath());
            return cacheFile.getCanonicalFile().equals(otherFile.getCanonicalFile());
        } catch (IOException e) {
            return false;
        }
    }

    private boolean trySave() {
        try {
            synchronized (saveLock) {
                save();
            }
            return true;
        } catch (IOException e) {
            l.error("Unable to save cached votes to " + cacheFile, e);
            return false;
        }
    }
}
