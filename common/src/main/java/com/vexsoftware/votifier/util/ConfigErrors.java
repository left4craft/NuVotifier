package com.vexsoftware.votifier.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ConfigErrors {
    // SnakeYAML names the context first and the problem last. toml4j quotes the config after the line number.
    private static final Pattern YAML_POSITION = Pattern.compile("^ in .*, (line \\d+, column \\d+)", Pattern.MULTILINE);
    private static final Pattern TOML_POSITION = Pattern.compile(" on (line \\d+)");

    private ConfigErrors() {
    }

    /**
     * Describes why a config cannot be read. Log this instead of the error, whose message can quote a token.
     */
    public static String describe(String file, Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            String position = findPosition(String.valueOf(t.getMessage()));
            if (position != null) return "Unable to read " + file + ", see " + position + ".";
        }
        return "Unable to read " + file + ".";
    }

    private static String findPosition(String message) {
        String position = null;
        Matcher yaml = YAML_POSITION.matcher(message);
        while (yaml.find()) position = yaml.group(1);
        if (position != null) return position;

        Matcher toml = TOML_POSITION.matcher(message);
        return toml.find() ? toml.group(1) : null;
    }
}
