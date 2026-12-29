package com.vexsoftware.votifier.sponge;

import com.vexsoftware.votifier.util.KeyCreator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.slf4j.Logger;
import org.spongepowered.api.Server;
import org.spongepowered.api.Sponge;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

public class NuVotifierTest {
    @TempDir
    Path dir;

    private boolean load(NuVotifier plugin, String tokens) throws IOException {
        // Port -1 loads everything but the listener.
        Files.writeString(dir.resolve("config.yml"), "port: -1\ntokens: " + tokens + "\n");
        return plugin.reload();
    }

    @Test
    public void testTokenNamesWithDots() throws IOException {
        NuVotifier plugin = new NuVotifier();
        plugin.logger = mock(Logger.class);
        plugin.configDir = dir.toFile();
        Server server = mock(Server.class);
        when(server.getBoundAddress()).thenReturn(Optional.empty());

        try (MockedStatic<Sponge> sponge = mockStatic(Sponge.class)) {
            sponge.when(Sponge::getServer).thenReturn(server);

            assertTrue(load(plugin, "{default: a, minecraft-server-list.com: b}"));
            assertEquals(Map.of("default", KeyCreator.createKeyFrom("a"),
                    "minecraft-server-list.com", KeyCreator.createKeyFrom("b")), plugin.getTokens());
        }
    }

    @Test
    public void testUnreadableConfigIsNotQuoted() throws IOException {
        NuVotifier plugin = new NuVotifier();
        plugin.logger = mock(Logger.class);
        plugin.configDir = dir.toFile();
        Server server = mock(Server.class);
        when(server.getBoundAddress()).thenReturn(Optional.empty());

        try (MockedStatic<Sponge> sponge = mockStatic(Sponge.class)) {
            sponge.when(Sponge::getServer).thenReturn(server);

            assertFalse(load(plugin, "\n  default: SECRET: x"));
            verify(plugin.logger).error("Unable to read config.yml, see line 3, column 18.");
            verify(plugin.logger, never()).error(anyString(), any(Throwable.class));
        }
    }

    @Test
    public void testRemovedTokensStopWorkingOnReload() throws IOException {
        NuVotifier plugin = new NuVotifier();
        plugin.logger = mock(Logger.class);
        plugin.configDir = dir.toFile();
        Server server = mock(Server.class);
        when(server.getBoundAddress()).thenReturn(Optional.empty());

        try (MockedStatic<Sponge> sponge = mockStatic(Sponge.class)) {
            sponge.when(Sponge::getServer).thenReturn(server);

            assertTrue(load(plugin, "{default: a, site: b, old: c}"));
            assertEquals(Set.of("default", "site", "old"), plugin.getTokens().keySet());

            assertTrue(load(plugin, "{site: b}"));
            assertEquals(Set.of("site"), plugin.getTokens().keySet());

            // A broken config must not bring the previous one back to life.
            assertFalse(load(plugin, "{site: ["));
        }
    }
}
