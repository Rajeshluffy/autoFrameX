package com.framework.observability;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.testng.Assert;
import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;
import org.testng.TestNG;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

/**
 * The {@code retryCount} of a test event was {@code getCurrentInvocationCount() - 1}. That counts how often TestNG has
 * run the method (an {@code invocationCount} of 3 gives 0, 1, 2 on its three runs: "2 retries" for a test that was never
 * retried) and says nothing about retries. A run that is the retry of a failed one is what counts.
 */
public class RetryCountTest {

	public static class RetryOnce implements IRetryAnalyzer {
		@Override
		public boolean retry(ITestResult result) {
			return Flaky.attemptInInvocation == 1;
		}
	}

	/** Not run by the outer suite: public nested classes are only run by the TestNG started in the test below. */
	public static class Flaky {
		static final List<Integer> RETRY_COUNTS = Collections.synchronizedList(new ArrayList<>());
		static int attemptInInvocation;

		@Test(invocationCount = 2, retryAnalyzer = RetryOnce.class)
		public void failsOnItsFirstAttemptOfEachInvocation() {
			attemptInInvocation++;
			if (attemptInInvocation == 1) {
				throw new IllegalStateException("page was not ready");
			}
			attemptInInvocation = 0;
		}

		@AfterMethod(alwaysRun = true)
		public void record(ITestResult result) {
			RETRY_COUNTS.add(RetryCount.of(result));
		}
	}

	public static class NeverRetried {
		static final List<Integer> RETRY_COUNTS = Collections.synchronizedList(new ArrayList<>());

		@Test(invocationCount = 3)
		public void passes() {
			// three runs, no retry
		}

		@AfterMethod(alwaysRun = true)
		public void record(ITestResult result) {
			RETRY_COUNTS.add(RetryCount.of(result));
		}
	}

	private static void run(Class<?> testClass) {
		TestNG testng = new TestNG(false);
		testng.setTestClasses(new Class<?>[] { testClass });
		testng.setUseDefaultListeners(false);
		testng.run();
	}

	@Test
	public void aRetryIsCountedAndTheNextInvocationStartsAgainAtZero() {
		Flaky.RETRY_COUNTS.clear();
		Flaky.attemptInInvocation = 0;

		run(Flaky.class);

		Assert.assertEquals(Flaky.RETRY_COUNTS, List.of(0, 1, 0, 1),
				"each invocation: the first attempt is no retry, the second is the first retry");
	}

	@Test
	public void runningAMethodSeveralTimesIsNotRetrying() {
		NeverRetried.RETRY_COUNTS.clear();

		run(NeverRetried.class);

		Assert.assertEquals(NeverRetried.RETRY_COUNTS, List.of(0, 0, 0));
	}

	@Test
	public void aMissingResultCountsAsNoRetry() {
		Assert.assertEquals(RetryCount.of(null), 0);
	}
}
