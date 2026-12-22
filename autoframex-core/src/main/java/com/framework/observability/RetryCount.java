package com.framework.observability;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import org.testng.ITestResult;

/**
 * How many times the attempt in {@code result} has been retried.
 *
 * <p>It was {@code getCurrentInvocationCount() - 1}, which counts how often the method has run (an
 * {@code invocationCount} of 3 gave 0, 1, 2 for a test that was never retried) and ignores retries altogether. Core has
 * no dependency on the retry analyzer, so this reads what TestNG itself keeps: when an attempt is retried, TestNG marks
 * its result {@code wasRetried()} before the next attempt starts. Each call remembers the attempt it was asked about; the
 * next call for the same test invocation (same method, instance and parameters) is a retry exactly when that attempt was
 * marked, and counts one more than it. Call it once per attempt, from the attempt's own thread, after the test method
 * (the framework does, in {@code Reporter}'s {@code @AfterMethod}).
 */
public final class RetryCount {

    private record Attempt(ITestResult result, int retries) {
    }

    private static final ConcurrentMap<String, Attempt> LAST_ATTEMPT = new ConcurrentHashMap<>();

    private RetryCount() {
    }

    /** @return the number of earlier attempts of this test invocation that were retried; 0 for a first attempt or an unknown result */
    public static int of(ITestResult result) {
        if (result == null || result.getMethod() == null) {
            return 0;
        }
        String key = result.getMethod().getQualifiedName()
                + '@' + System.identityHashCode(result.getInstance())
                + '_' + Arrays.deepHashCode(result.getParameters());
        int[] retries = new int[1];
        LAST_ATTEMPT.compute(key, (k, previous) -> {
            if (previous != null && previous.result() == result) {
                retries[0] = previous.retries();          // asked twice about the same attempt
                return previous;
            }
            retries[0] = previous != null && previous.result().wasRetried() ? previous.retries() + 1 : 0;
            return new Attempt(result, retries[0]);
        });
        return retries[0];
    }
}
