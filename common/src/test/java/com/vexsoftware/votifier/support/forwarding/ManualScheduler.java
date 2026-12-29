package com.vexsoftware.votifier.support.forwarding;

import com.vexsoftware.votifier.platform.scheduler.ScheduledVotifierTask;
import com.vexsoftware.votifier.platform.scheduler.VotifierScheduler;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs tasks when the test says so. Cancelling is only recorded, like for a task that has started already.
 */
public class ManualScheduler implements VotifierScheduler {
    private final List<Runnable> delayed = new ArrayList<>();
    private final List<Runnable> repeating = new ArrayList<>();
    public int cancelled;

    @Override
    public ScheduledVotifierTask delayedOnPool(Runnable runnable, int delay, TimeUnit unit) {
        delayed.add(runnable);
        return () -> cancelled++;
    }

    @Override
    public ScheduledVotifierTask repeatOnPool(Runnable runnable, int delay, int repeat, TimeUnit unit) {
        repeating.add(runnable);
        return () -> cancelled++;
    }

    public void runDelayed() {
        while (!delayed.isEmpty()) runNextDelayed();
    }

    public void runNextDelayed() {
        delayed.remove(0).run();
    }

    public void runRepeating() {
        repeating.forEach(Runnable::run);
    }
}
