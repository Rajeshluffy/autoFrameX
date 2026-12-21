package com.framework.testng;

import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.ScriptTimeoutException;
import org.openqa.selenium.TimeoutException;
import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.observability.FailureCategorizer;

/**
 * Selenium's exceptions are matched by class name, because core has no Selenium dependency. The match used to be on the
 * exact name, so a subclass of {@code TimeoutException} or {@code NoSuchElementException} (a project's own, or one a
 * later Selenium adds) came out as UNKNOWN, and so did a script timeout.
 */
public class FailureCategorizerSeleniumTest {

	private static final class ProjectTimeout extends TimeoutException {
		private static final long serialVersionUID = 1L;

		ProjectTimeout(String message) {
			super(message);
		}
	}

	private static final class ProjectMissingElement extends NoSuchElementException {
		private static final long serialVersionUID = 1L;

		ProjectMissingElement(String message) {
			super(message);
		}
	}

	@Test
	public void theSeleniumExceptionsThemselvesAreStillRecognised() {
		Assert.assertEquals(FailureCategorizer.categorize(new TimeoutException("waited")), "TIMEOUT");
		Assert.assertEquals(FailureCategorizer.categorize(new NoSuchElementException("no such element")), "ELEMENT_NOT_FOUND");
	}

	@Test
	public void aSubclassIsRecognisedToo() {
		Assert.assertEquals(FailureCategorizer.categorize(new ProjectTimeout("project wait timed out")), "TIMEOUT");
		Assert.assertEquals(FailureCategorizer.categorize(new ProjectMissingElement("project locator")), "ELEMENT_NOT_FOUND");
	}

	@Test
	public void aScriptTimeoutIsATimeout() {
		Assert.assertEquals(FailureCategorizer.categorize(new ScriptTimeoutException("script took too long")), "TIMEOUT");
	}

	@Test
	public void aSeleniumExceptionInsideAnotherIsFound() {
		Assert.assertEquals(FailureCategorizer.categorize(new RuntimeException("wrapped", new TimeoutException("inner"))),
				"TIMEOUT");
	}
}
