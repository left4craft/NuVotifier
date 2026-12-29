package com.vexsoftware.votifier.net.protocol.v1crypto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

public class RSAIOTest {
    @Test
    public void testDamagedKeyIsNotQuoted(@TempDir Path dir) throws Exception {
        byte[] damaged = "MIIEsecret!".getBytes(StandardCharsets.UTF_8);
        Files.write(dir.resolve("private.key"), damaged);

        Exception error = assertThrows(IllegalArgumentException.class, () -> RSAIO.readB64File(dir.toFile(), "private.key"));
        assertTrue(error.getMessage().contains("private.key"));
        assertFalse(error.toString().contains("secret"));
        assertFalse(error.toString().contains(Base64.getEncoder().encodeToString(damaged)));
    }
}
