package com.vexsoftware.votifier.util;

import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.junit.jupiter.api.Assertions.*;

public class LogEscaperTest {
    private static final String FORGED = "x\r\n[INFO] forged";

    private static String print(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }

    @Test
    public void testEscapesText() {
        assertEquals("x\\r\\n[INFO] forged", LogEscaper.escape(FORGED));
        assertEquals("\\t\\u001b\\u0085\\u2028\\u2029\\u202e",
                LogEscaper.escape("\t" + (char) 0x1b + (char) 0x85 + (char) 0x2028 + (char) 0x2029 + (char) 0x202e));
        assertEquals("null", LogEscaper.escape((String) null));
    }

    @Test
    public void testLooksAtWholeCodePoints() {
        String tag = new String(Character.toChars(0xE0001)); // invisible formatting outside the BMP
        String emoji = new String(Character.toChars(0x1F600));
        assertEquals(emoji + "\\udb40\\udc01", LogEscaper.escape(emoji + tag));
        assertSame(emoji, LogEscaper.escape(emoji));
        assertFalse(LogEscaper.escape(new Exception(tag)).getMessage().contains(tag));
    }

    @Test
    public void testLeavesSafeTextAlone() {
        String text = "Minecraft-Server-List.com J\u00fcrgen \\n {}";
        assertSame(text, LogEscaper.escape(text));
        String escaped = LogEscaper.escape(FORGED);
        assertSame(escaped, LogEscaper.escape(escaped));
    }

    @Test
    public void testLeavesSafeThrowableAlone() {
        Throwable safe = new RuntimeException("safe", new QuietNullException());
        assertSame(safe, LogEscaper.escape(safe));
        assertNull(LogEscaper.escape((Throwable) null));
    }

    @Test
    public void testEscapesWholeThrowable() {
        RuntimeException original = new RuntimeException("outer", new IllegalStateException(FORGED));
        original.addSuppressed(new IllegalArgumentException(FORGED));

        Throwable escaped = LogEscaper.escape(original);
        String printed = print(escaped);
        assertFalse(printed.contains("\n[INFO] forged"), printed);
        assertTrue(printed.contains("java.lang.IllegalStateException: x\\r\\n[INFO] forged"), printed);
        assertTrue(printed.contains("java.lang.IllegalArgumentException: x\\r\\n[INFO] forged"), printed);
        assertArrayEquals(original.getStackTrace(), escaped.getStackTrace());
    }

    @Test
    public void testSurvivesCyclicCauses() {
        RuntimeException a = new RuntimeException(FORGED);
        RuntimeException b = new RuntimeException("b", a);
        a.initCause(b);
        assertFalse(print(LogEscaper.escape(a)).contains("\n[INFO] forged"));
    }

    private static class QuietNullException extends Exception {
        @Override
        public synchronized Throwable fillInStackTrace() {
            return null;
        }
    }
}
