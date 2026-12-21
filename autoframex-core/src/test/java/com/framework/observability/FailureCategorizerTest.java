package com.framework.observability;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLHandshakeException;

import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.exception.TestStepFailedException;

/**
 * The failure category written into every test event. A step reported as failed ({@code reportStep(..., "fail")}, the
 * way most framework failures end), a read timeout and a DNS failure all came out as UNKNOWN, so a dashboard grouped by
 * category showed most failures as "unknown".
 */
public class FailureCategorizerTest {

	@Test
	public void aStepReportedAsFailedIsAnAssertionNotUnknown() {
		Assert.assertEquals(FailureCategorizer.categorize(new TestStepFailedException("Test failed: Save is clicked")),
				"ASSERTION");
	}

	@Test
	public void aFailedAssertionIsAnAssertion() {
		Assert.assertEquals(FailureCategorizer.categorize(new AssertionError("expected [5] but found [4]")), "ASSERTION");
	}

	@Test
	public void networkFailuresAreNetwork() {
		Assert.assertEquals(FailureCategorizer.categorize(new ConnectException("refused")), "NETWORK");
		Assert.assertEquals(FailureCategorizer.categorize(new SocketTimeoutException("Read timed out")), "NETWORK");
		Assert.assertEquals(FailureCategorizer.categorize(new UnknownHostException("api.example.invalid")), "NETWORK");
		Assert.assertEquals(FailureCategorizer.categorize(new HttpTimeoutException("request timed out")), "NETWORK");
		Assert.assertEquals(FailureCategorizer.categorize(new SSLHandshakeException("no cipher suites in common")), "NETWORK");
	}

	@Test
	public void aTimeoutThatIsNotANetworkCallIsATimeout() {
		Assert.assertEquals(FailureCategorizer.categorize(new TimeoutException("future did not complete")), "TIMEOUT");
	}

	@Test
	public void theCauseIsLookedAtWhenTheOuterExceptionSaysNothing() {
		Assert.assertEquals(FailureCategorizer.categorize(new RuntimeException("call failed", new UnknownHostException("x"))),
				"NETWORK");
		Assert.assertEquals(FailureCategorizer.categorize(
				new IllegalStateException("outer", new RuntimeException("middle", new SocketTimeoutException("deep")))),
				"NETWORK");
	}

	@Test
	public void anExceptionWithNoClueIsUnknown() {
		Assert.assertEquals(FailureCategorizer.categorize(new IllegalStateException("something")), "UNKNOWN");
		Assert.assertEquals(FailureCategorizer.categorize(null), "UNKNOWN");
	}

	@Test
	public void aLoopInTheCauseChainEndsInsteadOfOverflowingTheStack() {
		final class Loop extends RuntimeException {
			private static final long serialVersionUID = 1L;
			private transient Throwable other;

			@Override
			public synchronized Throwable getCause() {
				return other;
			}
		}
		Loop a = new Loop();
		Loop b = new Loop();
		a.other = b;
		b.other = a;

		Assert.assertEquals(FailureCategorizer.categorize(a), "UNKNOWN");
	}
}
