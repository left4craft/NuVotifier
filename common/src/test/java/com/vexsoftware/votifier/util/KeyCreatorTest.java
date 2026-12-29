package com.vexsoftware.votifier.util;

import com.vexsoftware.votifier.platform.LoggingAdapter;
import org.junit.jupiter.api.Test;

import java.security.Key;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

public class KeyCreatorTest {

    @Test
    public void testOnlyPlainValuesAreTokens() {
        LoggingAdapter logger = mock(LoggingAdapter.class);
        Map<Object, Object> tokens = new HashMap<>(Map.of("text", "a", "number", 123, "boolean", true,
                "list", Collections.singletonList("SECRET"), "map", Collections.singletonMap("a", "SECRET")));
        tokens.put("nothing", null);

        Map<String, Key> keys = KeyCreator.createKeysFrom(tokens, logger);
        assertEquals(Set.of("text", "number", "boolean"), keys.keySet());
        assertEquals(KeyCreator.createKeyFrom("123"), keys.get("number"));
        assertEquals(KeyCreator.createKeyFrom("true"), keys.get("boolean"));

        for (String skipped : new String[]{"list", "map", "nothing"}) {
            verify(logger).warn(contains("website " + skipped + ","));
        }
        assertFalse(mockingDetails(logger).getInvocations().toString().contains("SECRET"));
    }
}
