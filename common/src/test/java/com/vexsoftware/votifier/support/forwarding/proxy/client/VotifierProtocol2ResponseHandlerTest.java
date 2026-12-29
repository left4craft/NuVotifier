package com.vexsoftware.votifier.support.forwarding.proxy.client;

import com.vexsoftware.votifier.model.Vote;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class VotifierProtocol2ResponseHandlerTest {
    @Test
    public void testChallengeIsEscapedForLogs() {
        VoteRequest request = new VoteRequest("a\rb", new Vote("site", "player", "address", "1"));
        assertTrue(request.toString().startsWith("VoteRequest{challenge='a\\rb', "), request.toString());
        assertEquals("a\rb", request.getChallenge());
    }

    @Test
    public void testBackendErrorIsEscaped() {
        VotifierResponseHandler handler = mock(VotifierResponseHandler.class);
        new EmbeddedChannel(new VotifierProtocol2ResponseHandler(handler))
                .writeInbound("{\"status\":\"error\",\"cause\":\"a\\nb\",\"error\":\"c\\r\\nd\"}");

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(handler).onFailure(error.capture());
        assertEquals("Remote server error: a\\nb: c\\r\\nd", error.getValue().getMessage());
    }
}
