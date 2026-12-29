package com.vexsoftware.votifier.util;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Makes text that came from the network safe to log, so it cannot start a log line of its own. Escaping text that is
 * already escaped changes nothing.
 */
public final class LogEscaper {
    private LogEscaper() {
        throw new AssertionError();
    }

    /**
     * Escapes line breaks, other control characters and invisible formatting characters.
     *
     * @param text The text to escape
     * @return The escaped text, or "null"
     */
    public static String escape(String text) {
        if (text == null) return "null";

        if (text.codePoints().noneMatch(LogEscaper::isUnsafe)) return text;

        StringBuilder escaped = new StringBuilder(text.length() + 16);
        text.codePoints().forEach(c -> {
            if (!isUnsafe(c)) escaped.appendCodePoint(c);
            else if (c == '\n') escaped.append("\\n");
            else if (c == '\r') escaped.append("\\r");
            else if (c == '\t') escaped.append("\\t");
            else for (char unit : Character.toChars(c)) escaped.append(String.format("\\u%04x", (int) unit));
        });
        return escaped.toString();
    }

    /**
     * Escapes the messages of a throwable, its causes and its suppressed exceptions.
     *
     * @param throwable The throwable to escape
     * @return The same throwable if it was safe already, otherwise a copy that keeps the stack traces
     */
    public static Throwable escape(Throwable throwable) {
        return isUnsafe(throwable, identitySet()) ? copy(throwable, identitySet()) : throwable;
    }

    private static boolean isUnsafe(int c) {
        // The last two are the Unicode line and paragraph separators.
        return Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029;
    }

    private static boolean isUnsafe(Throwable t, Set<Throwable> seen) {
        if (t == null || !seen.add(t)) return false;

        String text = t.toString();
        if (text != null && text.codePoints().anyMatch(LogEscaper::isUnsafe)) return true;
        for (Throwable suppressed : t.getSuppressed()) {
            if (isUnsafe(suppressed, seen)) return true;
        }
        return isUnsafe(t.getCause(), seen);
    }

    private static Throwable copy(Throwable t, Set<Throwable> seen) {
        if (t == null || !seen.add(t)) return null;

        Throwable copy = new EscapedException(escape(t.toString()), copy(t.getCause(), seen));
        copy.setStackTrace(t.getStackTrace());
        for (Throwable suppressed : t.getSuppressed()) {
            Throwable suppressedCopy = copy(suppressed, seen);
            if (suppressedCopy != null) copy.addSuppressed(suppressedCopy);
        }
        return copy;
    }

    private static Set<Throwable> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    /**
     * Stands in for an exception with an unsafe message. Its own message starts with the original type.
     */
    private static final class EscapedException extends Exception {
        private EscapedException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
