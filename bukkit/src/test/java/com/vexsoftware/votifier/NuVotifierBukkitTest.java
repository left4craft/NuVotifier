package com.vexsoftware.votifier;

import com.vexsoftware.votifier.net.VotifierServerBootstrap;
import com.vexsoftware.votifier.util.KeyCreator;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

public class NuVotifierBukkitTest {
    @TempDir
    Path dir;

    private void load(NuVotifierBukkit plugin, String tokens) throws IOException {
        // Port -1 loads everything but the listener.
        Files.writeString(dir.resolve("config.yml"), "port: -1\ntokens: " + tokens + "\n");
        assertTrue(plugin.reload());
    }

    @Test
    public void testRemovedTokensStopWorkingOnReload() throws IOException {
        // Only the server itself can construct a plugin.
        NuVotifierBukkit plugin = mock(NuVotifierBukkit.class, CALLS_REAL_METHODS);
        doReturn(dir.toFile()).when(plugin).getDataFolder();
        doReturn(mock(Logger.class)).when(plugin).getLogger();

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));

            load(plugin, "{default: a, site: b, old: c}");
            assertEquals(Set.of("default", "site", "old"), plugin.getTokens().keySet());

            load(plugin, "{site: b}");
            assertEquals(Set.of("site"), plugin.getTokens().keySet());
        }
    }

    @Test
    public void testGeneratedTokenIsNotLogged() throws IOException {
        NuVotifierBukkit plugin = mock(NuVotifierBukkit.class, CALLS_REAL_METHODS);
        Logger logger = mock(Logger.class);
        doReturn(dir.toFile()).when(plugin).getDataFolder();
        doReturn(logger).when(plugin).getLogger();

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedConstruction<VotifierServerBootstrap> ignored = mockConstruction(VotifierServerBootstrap.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            doAnswer(call -> NuVotifierBukkit.class.getResourceAsStream("/" + call.getArgument(0)))
                    .when(plugin).getResource(anyString());

            // Once with the shipped config, once with a config that has no tokens.
            assertTrue(plugin.reload());
            assertNotLogged(logger);
            Files.writeString(dir.resolve("config.yml"), "port: -1\n");
            assertTrue(plugin.reload());
            assertNotLogged(logger);
        }
    }

    @Test
    public void testTokenNamesWithDots() throws IOException {
        NuVotifierBukkit plugin = mock(NuVotifierBukkit.class, CALLS_REAL_METHODS);
        Logger logger = mock(Logger.class);
        doReturn(dir.toFile()).when(plugin).getDataFolder();
        doReturn(logger).when(plugin).getLogger();

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));

            load(plugin, "{default: a, minecraft-server-list: c, minecraft-server-list.com: b, www.site.org: 123, list.net: [SECRET]}");
            assertEquals(Map.of("default", KeyCreator.createKeyFrom("a"),
                    "minecraft-server-list", KeyCreator.createKeyFrom("c"),
                    "minecraft-server-list.com", KeyCreator.createKeyFrom("b"),
                    "www.site.org", KeyCreator.createKeyFrom("123")), plugin.getTokens());
            verify(logger).warning(contains("list.net"));
            assertFalse(mockingDetails(logger).getInvocations().toString().contains("SECRET"));
        }
    }

    @Test
    public void testUnreadableConfigFailsTheLoad() throws IOException {
        NuVotifierBukkit plugin = mock(NuVotifierBukkit.class, CALLS_REAL_METHODS);
        Logger logger = mock(Logger.class);
        Logger bukkitLogger = mock(Logger.class);
        doReturn(dir.toFile()).when(plugin).getDataFolder();
        doReturn(logger).when(plugin).getLogger();

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedConstruction<VotifierServerBootstrap> bootstraps = mockConstruction(VotifierServerBootstrap.class)) {
            bukkit.when(Bukkit::getServer).thenReturn(mock(Server.class));
            bukkit.when(Bukkit::getLogger).thenReturn(bukkitLogger);

            String config = "tokens:\n  default: SECRET: x\n";
            Files.writeString(dir.resolve("config.yml"), config);
            assertFalse(plugin.reload());
            assertEquals(config, Files.readString(dir.resolve("config.yml")));
            assertTrue(bootstraps.constructed().isEmpty());
            verify(logger).severe("Unable to read config.yml, see line 2, column 18.");
            assertFalse(mockingDetails(logger).getInvocations().toString().contains("SECRET"));

            // A folder cannot be read either.
            Files.delete(dir.resolve("config.yml"));
            Files.createDirectory(dir.resolve("config.yml"));
            assertFalse(plugin.reload());
            assertTrue(bootstraps.constructed().isEmpty());
            verifyNoInteractions(bukkitLogger);
        }
    }

    private void assertNotLogged(Logger logger) throws IOException {
        String token = Files.readAllLines(dir.resolve("config.yml")).stream()
                .filter(line -> line.startsWith("  default: "))
                .map(line -> line.substring("  default: ".length()))
                .findFirst().orElseThrow();
        assertTrue(token.length() > 20);
        assertFalse(mockingDetails(logger).getInvocations().toString().contains(token));
    }
}
