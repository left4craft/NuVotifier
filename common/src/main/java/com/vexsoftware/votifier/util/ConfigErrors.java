package com.vexsoftware.votifier.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ConfigErrors {
    // SnakeYAML names the context first and the problem last. For a character that is not allowed it only has an offset.
    private static final Pattern YAML_POSITION = Pattern.compile("^ in .*, (line \\d+, column \\d+)", Pattern.MULTILINE);
    private static final Pattern YAML_OFFSET = Pattern.compile("^in \".*\", (position \\d+)$", Pattern.MULTILINE);
    // toml4j quotes the config after the line number, except in two messages that have the name of the key before it.
    private static final Pattern TOML_POSITION = Pattern.compile(
            "^(?:[A-Za-z ]+ on (line \\d+):|.* on (line \\d+)(?:\\. Make sure|$))", Pattern.MULTILINE);

    private ConfigErrors() {
    }

    /**
     * Describes why a config cannot be read. Log this instead of the error, whose message can quote a token.
     */
    public static String describe(String file, Throwable error) {
        String position = findPosition(error);
        return "Unable to read " + file + (position == null ? "." : ", see " + position + ".");
    }

    private static String findPosition(Throwable error) {
        if (error == null) return null;
        // The innermost error is the parser's own. The others can repeat its message in another form.
        String position = findPosition(error.getCause());
        if (position != null) return position;

        String message = String.valueOf(error.getMessage());
        Matcher yaml = YAML_POSITION.matcher(message);
        while (yaml.find()) position = yaml.group(1);
        if (position != null) return position;

        Matcher offset = YAML_OFFSET.matcher(error.toString()); // Not in the message.
        if (offset.find()) return offset.group(1);

        Matcher toml = TOML_POSITION.matcher(message);
        if (!toml.find()) return null;
        return toml.group(1) != null ? toml.group(1) : toml.group(2);
    }
}
