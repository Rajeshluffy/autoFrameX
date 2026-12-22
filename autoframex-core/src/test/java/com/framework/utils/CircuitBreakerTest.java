package com.framework.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.utils.RetryUtils.CircuitBreaker;
import com.framework.utils.RetryUtils.CircuitBreaker.State;
import com.framework.utils.RetryUtils.CircuitOpenException;

/**
 * The breaker's contract is CLOSED → OPEN → HALF_OPEN (one trial call) → CLOSED or OPEN again. HALF_OPEN let every
 * caller through, not one, so a service that was still down took the whole burst of calls waiting for the timeout; a
 * success of a call that began before the breaker opened closed it again; and a trial that ended in an
 * {@link Error} (a failed assertion, say) left it half open for good.
 */
public class CircuitBreakerTest {

	private static final long RESET_MS = 200;
	private static final long PAST_RESET_MS = 350;

	private static void fail(CircuitBreaker breaker) {
		try {
			breaker.execute(() -> {
				throw new IllegalStateException("service down");
			});
			Assert.fail("the action should have thrown");
		} catch (IllegalStateException expected) {
			// counted by the breaker
		}
	}

	private static CircuitBreaker openBreaker() throws InterruptedException {
		CircuitBreaker breaker = new CircuitBreaker("test", 2, RESET_MS);
		fail(breaker);
		fail(breaker);
		Assert.assertEquals(breaker.getState(), State.OPEN);
		return breaker;
	}

	// ------------------------------------------------------------ closed / open

	@Test
	public void opensAfterTheThresholdOfConsecutiveFailures() {
		CircuitBreaker breaker = new CircuitBreaker("test", 3, RESET_MS);

		fail(breaker);
		fail(breaker);
		Assert.assertEquals(breaker.getState(), State.CLOSED);
		fail(breaker);

		Assert.assertEquals(breaker.getState(), State.OPEN);
		Assert.assertThrows(CircuitOpenException.class, () -> breaker.execute(() -> "never runs"));
	}

	@Test
	public void aSuccessInBetweenResetsTheCount() {
		CircuitBreaker breaker = new CircuitBreaker("test", 2, RESET_MS);

		fail(breaker);
		Assert.assertEquals(breaker.execute(() -> "ok"), "ok");
		fail(breaker);

		Assert.assertEquals(breaker.getState(), State.CLOSED, "the failures were not consecutive");
	}

	@Test
	public void anOpenBreakerDoesNotRunTheAction() throws InterruptedException {
		CircuitBreaker breaker = openBreaker();
		AtomicInteger runs = new AtomicInteger();

		Assert.assertThrows(CircuitOpenException.class, () -> breaker.execute(() -> runs.incrementAndGet()));

		Assert.assertEquals(runs.get(), 0);
	}

	@Test
	public void aThresholdBelowOneIsRejected() {
		Assert.assertThrows(IllegalArgumentException.class, () -> new CircuitBreaker("test", 0));
		Assert.assertThrows(IllegalArgumentException.class, () -> new CircuitBreaker("test", 3, -1));
	}

	// -------------------------------------------------------------- half open

	@Test
	public void aSuccessfulTrialClosesTheBreaker() throws InterruptedException {
		CircuitBreaker breaker = openBreaker();
		Thread.sleep(PAST_RESET_MS);

		Assert.assertEquals(breaker.execute(() -> "back"), "back");

		Assert.assertEquals(breaker.getState(), State.CLOSED);
		Assert.assertEquals(breaker.getFailureCount(), 0);
		Assert.assertEquals(breaker.execute(() -> "normal again"), "normal again");
	}

	@Test
	public void aFailedTrialOpensTheBreakerAgainForAFullTimeout() throws InterruptedException {
		CircuitBreaker breaker = openBreaker();
		Thread.sleep(PAST_RESET_MS);

		fail(breaker);   // the trial

		Assert.assertEquals(breaker.getState(), State.OPEN);
		Assert.assertThrows(CircuitOpenException.class, () -> breaker.execute(() -> "rejected at once"));
	}

	@Test
	public void onlyOneTrialCallRunsWhileTheTrialIsInProgress() throws Exception {
		CircuitBreaker breaker = openBreaker();
		Thread.sleep(PAST_RESET_MS);
		CountDownLatch trialStarted = new CountDownLatch(1);
		CountDownLatch finishTrial = new CountDownLatch(1);
		AtomicInteger runs = new AtomicInteger();
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<String> trial = pool.submit(() -> breaker.execute(() -> {
				runs.incrementAndGet();
				trialStarted.countDown();
				await(finishTrial);
				return "trial";
			}));
			Assert.assertTrue(trialStarted.await(5, TimeUnit.SECONDS));
			Assert.assertEquals(breaker.getState(), State.HALF_OPEN);

			// Another caller while the trial is still running: rejected, the service is not hit.
			Assert.assertThrows(CircuitOpenException.class, () -> breaker.execute(() -> runs.incrementAndGet()));
			Assert.assertEquals(runs.get(), 1, "only the trial call reached the service");

			finishTrial.countDown();
			Assert.assertEquals(trial.get(5, TimeUnit.SECONDS), "trial");
			Assert.assertEquals(breaker.getState(), State.CLOSED);
		} finally {
			finishTrial.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	public void aBurstOfCallsAfterTheTimeoutSendsOnlyOneToTheService() throws Exception {
		CircuitBreaker breaker = openBreaker();
		Thread.sleep(PAST_RESET_MS);
		int callers = 8;
		CountDownLatch go = new CountDownLatch(1);
		AtomicInteger runs = new AtomicInteger();
		ExecutorService pool = Executors.newFixedThreadPool(callers);
		try {
			List<Future<String>> results = new ArrayList<>();
			for (int i = 0; i < callers; i++) {
				results.add(pool.submit(() -> {
					await(go);
					try {
						breaker.execute(() -> {
							runs.incrementAndGet();
							sleep(300);
							throw new IllegalStateException("still down");
						});
						return "ran";
					} catch (CircuitOpenException rejected) {
						return "rejected";
					} catch (IllegalStateException failed) {
						return "failed";
					}
				}));
			}
			go.countDown();
			int rejected = 0;
			for (Future<String> result : results) {
				if ("rejected".equals(result.get(10, TimeUnit.SECONDS))) {
					rejected++;
				}
			}

			Assert.assertEquals(runs.get(), 1, "one trial call, not " + runs.get());
			Assert.assertEquals(rejected, callers - 1);
			Assert.assertEquals(breaker.getState(), State.OPEN);
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	public void aTrialThatEndsInAnErrorOpensTheBreakerInsteadOfLeavingItHalfOpen() throws InterruptedException {
		CircuitBreaker breaker = openBreaker();
		Thread.sleep(PAST_RESET_MS);

		Assert.assertThrows(AssertionError.class, () -> breaker.execute(() -> {
			throw new AssertionError("expected 200 but was 503");
		}));

		Assert.assertEquals(breaker.getState(), State.OPEN, "a failed trial is a failed trial, whatever it threw");
		Assert.assertThrows(CircuitOpenException.class, () -> breaker.execute(() -> "rejected"));
	}

	// ---------------------------------------------------------- stale outcomes

	@Test
	public void aSlowCallThatSucceedsAfterTheBreakerOpenedDoesNotCloseIt() throws Exception {
		CircuitBreaker breaker = new CircuitBreaker("test", 1, 60_000);
		CountDownLatch slowStarted = new CountDownLatch(1);
		CountDownLatch finishSlow = new CountDownLatch(1);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<String> slow = pool.submit(() -> breaker.execute(() -> {
				slowStarted.countDown();
				await(finishSlow);
				return "late success";
			}));
			Assert.assertTrue(slowStarted.await(5, TimeUnit.SECONDS));
			fail(breaker);   // a newer call fails, so the breaker opens (threshold 1)
			Assert.assertEquals(breaker.getState(), State.OPEN);

			finishSlow.countDown();
			Assert.assertEquals(slow.get(5, TimeUnit.SECONDS), "late success");

			Assert.assertEquals(breaker.getState(), State.OPEN,
					"the call began before the breaker opened; its success says nothing about the service now");
		} finally {
			finishSlow.countDown();
			pool.shutdownNow();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(10, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}
}
