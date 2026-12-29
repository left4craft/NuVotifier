package com.vexsoftware.votifier.util;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

public class ConfigErrorsTest {

    @Test
    public void testYamlPosition() {
        // The last position is the problem, and the quoted config can look like a position too.
        Exception error = new RuntimeException("while parsing a block mapping\n in 'reader', line 1, column 1:\n    a: x\n    ^\n"
                + "expected <block end>\n in 'reader', line 3, column 2:\n     in 'x', line 7, column 7: SECRET on line 8\n     ^\n");
        assertEquals("Unable to read config.yml, see line 3, column 2.", ConfigErrors.describe("config.yml", error));
        assertEquals("Unable to read config.yml, see line 3, column 2.",
                ConfigErrors.describe("config.yml", new IOException("Failed", error)));
    }

    @Test
    public void testTomlPosition() {
        assertEquals("Unable to read config.toml, see line 2.", ConfigErrors.describe("config.toml",
                new IllegalStateException("Invalid value on line 2: site = SECRET on line 5")));
    }

    @Test
    public void testNoPosition() {
        assertEquals("Unable to read config.yml.", ConfigErrors.describe("config.yml", new IOException("SECRET")));
        assertEquals("Unable to read config.yml.", ConfigErrors.describe("config.yml", new IOException()));
    }
}
