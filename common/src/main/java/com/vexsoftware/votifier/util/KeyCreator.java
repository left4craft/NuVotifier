package com.vexsoftware.votifier.util;

import com.vexsoftware.votifier.platform.LoggingAdapter;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.HashMap;
import java.util.Map;

public class KeyCreator {
    public static Key createKeyFrom(String token) {
        return new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /**
     * Creates the keys for all tokens in a config, by service name. Only plain values can be a token, because
     * the text form of anything else is not in the config and can be guessed.
     */
    public static Map<String, Key> createKeysFrom(Map<?, ?> tokens, LoggingAdapter logger) {
        Map<String, Key> keys = new HashMap<>();
        tokens.forEach((service, token) -> {
            if (token instanceof String || token instanceof Number || token instanceof Boolean) {
                keys.put(service.toString(), createKeyFrom(token.toString()));
                logger.info("Loaded token for website: " + service);
            } else {
                logger.warn("Ignoring the token for website " + service + ", because it is not a plain value.");
            }
        });
        return keys;
    }
}
