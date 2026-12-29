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

        StringBuilder escaped = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isUnsafe(c)) {
                if (escaped == null) escaped = new StringBuilder(text.length() + 16).append(text, 0, i);
                switch (c) {
                    case '\n': escaped.append("\\n"); break;
                    case '\r': escaped.append("\\r"); break;
                    case '\t': escaped.append("\\t"); break;
                    default: escaped.append(String.format("\\u%04x", (int) c));
                }
            } else if (escaped != null) {
                escaped.append(c);
            }
        }
        return escaped == null ? text : escaped.toString();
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

    private static boolean isUnsafe(char c) {
        // The last two are the Unicode line and paragraph separators.
        return Character.isISOControl(c) || Character.getType(c) == Character.FORMAT || c == 0x2028 || c == 0x2029;
    }

    private static boolean isUnsafe(Throwable t, Set<Throwable> seen) {
        if (t == null || !seen.add(t)) return false;

        String text = t.toString();
        if (text != null && text.chars().anyMatch(c -> isUnsafe((char) c))) return true;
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
