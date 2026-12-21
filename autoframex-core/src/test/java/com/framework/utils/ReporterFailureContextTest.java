package com.framework.utils;

import java.lang.reflect.Method;
import java.util.List;
import java.util.stream.Collectors;

import org.testng.Assert;
import org.testng.annotations.Test;

import com.aventstack.extentreports.ExtentTest;
import com.aventstack.extentreports.model.Log;
import com.framework.exception.TestStepFailedException;

/**
 * A failed step in the report said what the test was doing ("Leads link is clicked") and, with a screenshot, what the page
 * looked like. Working out that the browser had been sent back to the login page meant opening the picture. A subclass
 * that knows more (a browser knows its URL and title) can now put that in words, in the report, right under the failure.
 */
public class ReporterFailureContextTest {

	private abstract static class ContextReporter extends Reporter {
		ContextReporter() {
			testcaseName = "ReporterFailureContext";   // an anonymous subclass has no class name to default to
			testDescription = "";
			authors = "framework";
			category = "Test";
		}

		@Override
		public long takeSnap() {
			return 0;
		}
	}

	@SuppressWarnings("unused")
	public void someTestMethod() {
	}

	private static List<String> detailsOf(ExtentTest node) {
		return node.getModel().getLogs().stream().map(Log::getDetails).collect(Collectors.toList());
	}

	private static ExtentTest startNode(Reporter reporter) throws Exception {
		ExtentReportManager.initReportInfrastructure("ReporterFailureContextTest");
		reporter.startTestCase();
		Method method = ReporterFailureContextTest.class.getDeclaredMethod("someTestMethod");
		reporter.setNode(method, null);
		return Reporter.captureCurrentNode();
	}

	@Test
	public void theContextIsWrittenRightAfterTheFailedStep() throws Exception {
		Reporter reporter = new ContextReporter() {
			@Override
			protected String failureContext() {
				return "Page at the failure: https://app.example/login | title: Login";
			}
		};
		ExtentTest node = startNode(reporter);

		Assert.expectThrows(TestStepFailedException.class, () -> reporter.reportStep("Leads link is clicked", "fail", false));

		List<String> steps = detailsOf(node);
		int failed = steps.indexOf("Leads link is clicked");
		Assert.assertTrue(failed >= 0, steps.toString());
		Assert.assertEquals(steps.get(failed + 1), "Page at the failure: https://app.example/login | title: Login");
	}

	@Test
	public void theFailureExceptionKeepsItsMessageSoTheRetryEngineStillRecognisesTheSameFailure() throws Exception {
		Reporter reporter = new ContextReporter() {
			@Override
			protected String failureContext() {
				return "Page at the failure: https://app.example/x";
			}
		};
		startNode(reporter);

		TestStepFailedException e = Assert.expectThrows(TestStepFailedException.class,
				() -> reporter.reportStep("Save is clicked", "fail", false));

		Assert.assertEquals(e.getMessage(), "Test failed: Save is clicked", "no URL in the message: it is compared between attempts");
	}

	@Test
	public void noContextMeansNoExtraLine() throws Exception {
		Reporter reporter = new ContextReporter() { };
		ExtentTest node = startNode(reporter);

		Assert.expectThrows(TestStepFailedException.class, () -> reporter.reportStep("Plain failure", "fail", false));

		List<String> steps = detailsOf(node);
		Assert.assertEquals(steps.get(steps.size() - 1), "Plain failure", steps.toString());
	}

	@Test
	public void aContextThatThrowsNeverHidesTheFailure() throws Exception {
		Reporter reporter = new ContextReporter() {
			@Override
			protected String failureContext() {
				throw new IllegalStateException("browser is gone");
			}
		};
		startNode(reporter);

		Assert.expectThrows(TestStepFailedException.class, () -> reporter.reportStep("Still fails", "fail", false));
	}

	@Test
	public void passingStepsAndWarningsGetNoContext() throws Exception {
		Reporter reporter = new ContextReporter() {
			@Override
			protected String failureContext() {
				return "SHOULD NOT APPEAR";
			}
		};
		ExtentTest node = startNode(reporter);

		reporter.reportStep("fine", "pass", false);
		reporter.reportStep("careful", "warning", false);

		Assert.assertFalse(detailsOf(node).contains("SHOULD NOT APPEAR"));
	}
}
