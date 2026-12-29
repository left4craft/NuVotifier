package com.vexsoftware.votifier.support.forwarding.proxy.client;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.util.LogEscaper;

public class VoteRequest {
    private final String challenge;
    private final Vote vote;

    public VoteRequest(String challenge, Vote vote) {
        this.challenge = challenge;
        this.vote = vote;
    }

    public String getChallenge() {
        return challenge;
    }

    public Vote getVote() {
        return vote;
    }

    @Override
    public String toString() {
        return "VoteRequest{" +
                "challenge='" + LogEscaper.escape(challenge) + '\'' +
                ", vote=" + vote +
                '}';
    }
}
