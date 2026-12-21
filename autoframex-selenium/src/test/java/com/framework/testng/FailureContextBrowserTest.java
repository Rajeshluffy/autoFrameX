package com.framework.testng;

import java.util.List;
import java.util.stream.Collectors;

import org.testng.Assert;
import org.testng.annotations.Test;

import com.aventstack.extentreports.ExtentTest;
import com.aventstack.extentreports.model.Log;
import com.framework.exception.TestStepFailedException;
import com.framework.testng.api.base.ProjectSpecificMethods;
import com.framework.utils.Reporter;
import com.framework.utils.TestMetadata;

/**
 * Real Chrome: a failed report step is followed, in the report, by the URL and title of the page the browser was on.
 * (The unit tests use fake drivers; this checks the line is produced through the real driver binding.) The step is failed
 * on purpose and the exception caught, so this test passes; its report node shows the deliberate failure.
 */
@TestMetadata(name = "FailureContextBrowserTest", authors = "framework", category = "Smoke")
public class FailureContextBrowserTest extends ProjectSpecificMethods {

	@Test
	public void aFailedStepIsFollowedByTheUrlAndTitleOfTheBrowsersPage() {
		getDriver().get("data:text/html,<title>Login page</title><p>please sign in</p>");
		ExtentTest node = Reporter.captureCurrentNode();

		Assert.expectThrows(TestStepFailedException.class,
				() -> reportStep("Deliberate failure: the Leads link is clicked", "fail", false));

		List<String> steps = node.getModel().getLogs().stream().map(Log::getDetails).collect(Collectors.toList());
		int failed = steps.indexOf("Deliberate failure: the Leads link is clicked");
		Assert.assertTrue(failed >= 0, steps.toString());
		String context = steps.get(failed + 1);
		Assert.assertTrue(context.startsWith("Page at the failure: data:text/html"), context);
		Assert.assertTrue(context.endsWith("title: Login page"), context);
	}
}
