package com.vexsoftware.votifier.net.protocol;

import com.google.gson.JsonObject;
import com.vexsoftware.votifier.VoteHandler;
import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.net.VotifierSession;
import com.vexsoftware.votifier.platform.VotifierPlugin;
import com.vexsoftware.votifier.util.KeyCreator;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/**
 * What an unauthenticated client can put into the logs of a server.
 */
public class VoteInboundHandlerTest {
    private final VotifierSession session = new VotifierSession();

    private String loggedErrorFor(String request) {
        VoteHandler handler = mock(VoteHandler.class);
        VotifierPlugin plugin = mock(VotifierPlugin.class);
        when(plugin.getTokens()).thenReturn(Collections.singletonMap("Known", KeyCreator.createKeyFrom("test")));

        EmbeddedChannel channel = new EmbeddedChannel(new VotifierProtocol2Decoder(), new VoteInboundHandler(handler));
        channel.attr(VotifierSession.KEY).set(session);
        channel.attr(VotifierPlugin.KEY).set(plugin);
        channel.writeInbound(request);

        ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
        verify(handler).onError(error.capture(), anyBoolean(), any());
        StringWriter out = new StringWriter();
        error.getValue().printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    @Test
    public void testUnknownServiceCannotForgeLogLines() {
        JsonObject payload = new Vote("x\r\nforged", "test", "test", "0").serialize();
        payload.addProperty("challenge", session.getChallenge());
        JsonObject request = new JsonObject();
        request.addProperty("payload", payload.toString());

        String log = loggedErrorFor(request.toString());
        assertTrue(log.contains("Unknown service 'x\\r\\nforged'"), log);
        assertFalse(log.contains("\nforged"), log);
    }

    @Test
    public void testParserErrorCannotForgeLogLines() {
        // Gson quotes the path to the error, which is made of names from the request.
        String log = loggedErrorFor("{\"x\\r\\nforged\":{]}");
        assertTrue(log.contains("x\\r\\nforged"), log);
        assertFalse(log.contains("\nforged"), log);
    }
}
