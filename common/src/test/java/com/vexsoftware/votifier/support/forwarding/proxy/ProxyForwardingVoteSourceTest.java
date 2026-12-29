package com.vexsoftware.votifier.support.forwarding.proxy;

import com.vexsoftware.votifier.model.Vote;
import com.vexsoftware.votifier.platform.LoggingAdapter;
import com.vexsoftware.votifier.platform.VotifierPlugin;
import com.vexsoftware.votifier.support.forwarding.ManualScheduler;
import com.vexsoftware.votifier.util.KeyCreator;
import io.netty.bootstrap.Bootstrap;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.nio.NioSocketChannel;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

public class ProxyForwardingVoteSourceTest {
    @Test
    @SuppressWarnings("deprecation") // like VotifierServerBootstrap
    public void testBackendCannotForgeLogLines() throws Exception {
        LoggingAdapter logger = mock(LoggingAdapter.class);
        VotifierPlugin plugin = mock(VotifierPlugin.class);
        when(plugin.getPluginLogger()).thenReturn(logger);
        when(plugin.getScheduler()).thenReturn(new ManualScheduler());
        when(plugin.isDebug()).thenReturn(true);

        NioEventLoopGroup group = new NioEventLoopGroup(1);
        try (ServerSocket backend = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            new ProxyForwardingVoteSource(plugin, () -> new Bootstrap().group(group).channel(NioSocketChannel.class),
                    Collections.singletonList(new ProxyForwardingVoteSource.BackendServer("backend",
                            new InetSocketAddress(backend.getInetAddress(), backend.getLocalPort()), KeyCreator.createKeyFrom("a"))),
                    null).forward(new Vote("site", "player", "address", "1"));

            backend.setSoTimeout(5000);
            try (Socket connection = backend.accept()) {
                connection.getOutputStream().write("VOTIFIER 2 challenge\n".getBytes(StandardCharsets.US_ASCII));
                assertNotEquals(-1, connection.getInputStream().read());
                // Not an error reply but broken JSON, which the parser quotes.
                connection.getOutputStream().write("{\"x\\r\\nforged\":{]}\n".getBytes(StandardCharsets.US_ASCII));

                ArgumentCaptor<Throwable> error = ArgumentCaptor.forClass(Throwable.class);
                verify(logger, timeout(5000)).error(startsWith("Unable to send vote"), error.capture());
                StringWriter out = new StringWriter();
                error.getValue().printStackTrace(new PrintWriter(out));
                assertTrue(out.toString().contains("x\\r\\nforged"), out.toString());
                assertFalse(out.toString().contains("\nforged"), out.toString());
            }
        } finally {
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS);
        }
    }
}
