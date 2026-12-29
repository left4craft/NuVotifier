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
        Exception invalidValue = new IllegalStateException("Invalid value on line 2: site = SECRET on line 5");
        assertEquals("Unable to read config.toml, see line 2.", ConfigErrors.describe("config.toml", invalidValue));
        assertEquals("Unable to read config.toml, see line 2.", ConfigErrors.describe("config.toml", new IOException(invalidValue)));
        // The two messages with the name of the key before the line.
        assertEquals("Unable to read config.toml, see line 2.", ConfigErrors.describe("config.toml",
                new IllegalStateException("\"site on line 123\" becomes a heterogeneous array on line 2")));
        assertEquals("Unable to read config.toml, see line 2.", ConfigErrors.describe("config.toml",
                new IllegalStateException("Invalid text after key \"site on line 123\" on line 2. Make sure to terminate the value or add a comment (#).")));
        // Only the first of several errors.
        assertEquals("Unable to read config.toml, see line 2.", ConfigErrors.describe("config.toml",
                new IllegalStateException("Duplicate key on line 2: a\nInvalid value on line 3: b = SECRET on line 5")));
    }

    @Test
    public void testYamlOffset() {
        // Like SnakeYAML's ReaderException, whose message has no position.
        Exception error = new RuntimeException("special characters are not allowed") {
            @Override
            public String toString() {
                return "unacceptable code point 'x' (0x1) special characters are not allowed\nin \"'reader'\", position 22";
            }
        };
        assertEquals("Unable to read config.yml, see position 22.", ConfigErrors.describe("config.yml", new IOException(error)));
    }

    @Test
    public void testNoPosition() {
        assertEquals("Unable to read config.yml.", ConfigErrors.describe("config.yml", new IOException("SECRET")));
        assertEquals("Unable to read config.yml.", ConfigErrors.describe("config.yml", new IOException()));
    }
}
