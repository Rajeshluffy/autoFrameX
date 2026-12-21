package com.framework.observability;

import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.Set;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLException;

import com.framework.exception.Categorized;
import com.framework.exception.TestStepFailedException;

/**
 * Stateless utility that maps a Throwable to a human-readable failure category.
 * Categories align with the observability schema's {@code failureCategory} field.
 *
 * <p>Deliberately has no compile-time dependency on Selenium or any other
 * test-technology library (TD-20's multi-module split — this class lives in
 * {@code autoframex-core}, which must stay usable by API-only/non-UI consumers).
 * Selenium-specific exceptions are matched by fully-qualified class name string
 * instead of {@code instanceof}, so they're still correctly categorized at
 * runtime (when {@code selenium-java} actually is on the classpath) without
 * {@code core} needing that dependency itself. Framework-thrown exceptions
 * that know their own category implement {@link Categorized} instead (see
 * {@code com.framework.selenium.exception.ElementNotFoundException}).
 */
public final class FailureCategorizer {

    /** Selenium exceptions that mean a wait or a script ran out of time. A subclass of one counts too. */
    private static final Set<String> SELENIUM_TIMEOUTS = Set.of(
            "org.openqa.selenium.TimeoutException",
            "org.openqa.selenium.ScriptTimeoutException");
    private static final Set<String> SELENIUM_MISSING_ELEMENTS = Set.of(
            "org.openqa.selenium.NoSuchElementException");

    /** Longest cause chain followed: a chain that loops back on itself must end, not overflow the stack. */
    private static final int MAX_CAUSE_DEPTH = 20;

    private FailureCategorizer() {}

    /**
     * Categorizes the given throwable.
     *
     * @param t the exception from a failed test (may be null)
     * @return one of: ASSERTION, TIMEOUT, ELEMENT_NOT_FOUND, NETWORK, UNKNOWN
     */
    public static String categorize(Throwable t) {
        return categorize(t, 0);
    }

    private static String categorize(Throwable t, int depth) {
        if (t == null || depth > MAX_CAUSE_DEPTH) return "UNKNOWN";
        if (t instanceof AssertionError)  return "ASSERTION";
        // A step reported as failed ("Leads link is clicked" did not happen): the test said so itself. It carries no
        // cause, so it used to come out UNKNOWN, as did most failures that end this way.
        if (t instanceof TestStepFailedException) return "ASSERTION";
        if (t instanceof Categorized categorized) return categorized.category();

        if (isOrExtends(t.getClass(), SELENIUM_TIMEOUTS))        return "TIMEOUT";
        if (isOrExtends(t.getClass(), SELENIUM_MISSING_ELEMENTS)) return "ELEMENT_NOT_FOUND";
        if (t instanceof TimeoutException)                       return "TIMEOUT";

        if (t instanceof SocketException            // includes ConnectException and NoRouteToHostException
         || t instanceof SocketTimeoutException     // a read or connect timeout is not a SocketException
         || t instanceof UnknownHostException       // nor is a DNS failure
         || t instanceof HttpTimeoutException       // java.net.http
         || t instanceof SSLException) return "NETWORK";

        // Check cause chain for wrapped exceptions
        Throwable cause = t.getCause();
        if (cause != null && cause != t) {
            return categorize(cause, depth + 1);
        }
        return "UNKNOWN";
    }

    /** Whether the class, or any class it extends, has one of the given names (no compile-time reference to it). */
    private static boolean isOrExtends(Class<?> type, Set<String> names) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (names.contains(c.getName())) {
                return true;
            }
        }
        return false;
    }
}
