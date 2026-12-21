package com.framework.testng.api.base;

import org.testng.IRetryAnalyzer;
import org.testng.ITestListener;
import org.testng.ITestResult;

/**
 * Tells {@link RetryEngine} that a test passed, so what it remembered about the failed attempts is dropped.
 *
 * <p>TestNG asks a retry analyzer only about failures, so a test that failed and then passed on its retry left its
 * retry count and last failure behind. The next invocation of the same method ({@code invocationCount}, a data
 * provider row, another {@code <test>}) then started with a retry already used and, if it failed the same way, was
 * judged "failed the same way twice" without a single retry.
 *
 * <p>Registered through {@code META-INF/services/org.testng.ITestNGListener}, next to {@link TestAnnotationTransformer}.
 */
public class RetryStateCleaner implements ITestListener {

    @Override
    public void onTestSuccess(ITestResult result) {
        IRetryAnalyzer analyzer = result.getMethod().getRetryAnalyzer(result);
        if (analyzer instanceof RetryEngine engine) {
            engine.forget(result);
        }
    }
}
