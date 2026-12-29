package com.vexsoftware.votifier.support.forwarding;

import com.vexsoftware.votifier.model.Vote;

import java.util.ArrayList;
import java.util.List;

/**
 * Passes votes on to the current forwarding source, and holds them while a reload replaces it.
 * <p>
 * Votes can arrive on the network threads, which a reload waits for. So this has a lock of its own, which is never held
 * while waiting for them.
 */
public class ReloadableVoteSource {
    private final List<Vote> held = new ArrayList<>();
    private ForwardingVoteSource source;
    private boolean closed = true;

    public synchronized void forward(Vote v) {
        if (closed) held.add(v);
        else if (source != null) source.forward(v);
    }

    /**
     * Halts the current source. Votes are held until the next call to {@link #open}.
     */
    public synchronized void close() {
        closed = true;
        ForwardingVoteSource old = source;
        source = null;
        if (old != null) old.halt();
    }

    /**
     * @param newSource The source to use from now on, or null if votes are not forwarded
     */
    public synchronized void open(ForwardingVoteSource newSource) {
        source = newSource;
        closed = false;
        List<Vote> votes = new ArrayList<>(held);
        held.clear();
        votes.forEach(this::forward);
    }
}
