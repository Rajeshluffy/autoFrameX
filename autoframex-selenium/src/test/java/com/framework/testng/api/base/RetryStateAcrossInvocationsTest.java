package com.framework.testng.api.base;

import java.util.concurrent.atomic.AtomicInteger;

import org.testng.Assert;
import org.testng.TestListenerAdapter;
import org.testng.TestNG;
import org.testng.annotations.Test;

/**
 * {@link RetryEngine} lives as long as the test method, and {@code invocationCount} runs the method several times.
 * What one invocation used up was never forgotten: a test that failed once and passed on its retry left its retry
 * count and last failure behind, so the next invocation, failing the same way, was "failed the same way twice" with
 * no retry at all. This runs real TestNG, with the framework's own listeners (the annotation transformer and
 * {@link RetryStateCleaner}) found through the service file. (A test that gives up is in {@link RetryEngineTest}: a
 * nested run that ends in failure would show up as a failure of this suite.)
 */
public class RetryStateAcrossInvocationsTest {

	/** Not run by the outer suite: public nested classes are only run by the TestNG started in the tests below. */
	public static class FlakyEveryTime {
		static final AtomicInteger ATTEMPTS = new AtomicInteger();
		static boolean failNext = true;

		@Retry(limit = 1)
		@Test(invocationCount = 3)
		public void failsOncePerInvocation() {
			ATTEMPTS.incrementAndGet();
			if (failNext) {
				failNext = false;
				throw new IllegalStateException("page was not ready");
			}
			failNext = true;   // the next invocation fails once again, the same way
		}
	}

	private static TestListenerAdapter run(Class<?> testClass) {
		TestNG testng = new TestNG(false);
		TestListenerAdapter results = new TestListenerAdapter();
		testng.setTestClasses(new Class<?>[] { testClass });
		testng.addListener(results);
		testng.setUseDefaultListeners(false);
		testng.run();
		return results;
	}

	@Test
	public void aTestThatPassedOnItsRetryStartsTheNextInvocationWithItsRetryIntact() {
		FlakyEveryTime.ATTEMPTS.set(0);
		FlakyEveryTime.failNext = true;

		TestListenerAdapter results = run(FlakyEveryTime.class);

		Assert.assertEquals(FlakyEveryTime.ATTEMPTS.get(), 6, "each of the 3 invocations failed once and was retried once");
		Assert.assertEquals(results.getPassedTests().size(), 3, "all three invocations pass on their retry");
		Assert.assertEquals(results.getFailedTests().size(), 0);
	}
}
