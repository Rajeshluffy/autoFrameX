package com.framework.utils;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * A copy of an exception whose message (and its causes' messages) has been run through
 * {@link EncryptionUtils#maskSensitiveValues}. The Extent report prints an exception's message and stack trace as they
 * are, so a JDBC or HTTP error carrying {@code password=...} or a tokenised URL used to land in the HTML unmasked.
 *
 * <p>The copy keeps the original class name (in {@code toString()}) and its stack frames, so the report reads the same;
 * only the secret is replaced. {@link #of} hands back the original when there is nothing to mask, so an ordinary
 * failure is reported exactly as before.
 */
final class MaskedThrowable extends RuntimeException {

    private static final long serialVersionUID = 1L;
    private static final int MAX_CAUSE_DEPTH = 20;

    private final String originalClassName;

    private MaskedThrowable(String originalClassName, String maskedMessage) {
        super(maskedMessage);
        this.originalClassName = originalClassName;
    }

    /** @return {@code thrown} itself when nothing in it needs masking, else a masked copy of it and its causes */
    static Throwable of(Throwable thrown) {
        if (thrown == null) {
            return null;
        }
        String before = stackTraceOf(thrown);
        return before.equals(EncryptionUtils.maskSensitiveValues(before)) ? thrown : copy(thrown, 0);
    }

    private static Throwable copy(Throwable original, int depth) {
        MaskedThrowable copy = new MaskedThrowable(original.getClass().getName(),
                EncryptionUtils.maskSensitiveValues(original.getMessage()));
        copy.setStackTrace(original.getStackTrace());
        Throwable cause = original.getCause();
        if (cause != null && cause != original && depth < MAX_CAUSE_DEPTH) {
            copy.initCause(copy(cause, depth + 1));
        }
        return copy;
    }

    @Override
    public String toString() {
        String message = getMessage();
        return message == null ? originalClassName : originalClassName + ": " + message;
    }

    private static String stackTraceOf(Throwable thrown) {
        StringWriter text = new StringWriter();
        thrown.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
