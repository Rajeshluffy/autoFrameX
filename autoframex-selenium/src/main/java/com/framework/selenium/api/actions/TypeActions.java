package com.framework.selenium.api.actions;

import com.framework.exception.TestStepFailedException;
import com.framework.utils.StepReporter;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.remote.RemoteWebDriver;

import com.framework.utils.PerfClock;
import com.framework.utils.WaitUtils;

/** Text-entry operations — extracted from {@code SeleniumBase} as part of the TD-07 composition refactor. */
public class TypeActions {

	private final StepReporter reporter;
	private final ElementWaiter waitActions;
	private final java.util.function.Supplier<RemoteWebDriver> driverSupplier;

	public TypeActions(StepReporter reporter, ElementWaiter waitActions) {
		this(() -> null, reporter, waitActions);
	}

	/** The driver is used only to describe an element in a failure message without waiting for the implicit wait. */
	public TypeActions(java.util.function.Supplier<RemoteWebDriver> driverSupplier, StepReporter reporter,
			ElementWaiter waitActions) {
		this.driverSupplier = driverSupplier;
		this.reporter = reporter;
		this.waitActions = waitActions;
	}

	private String describe(WebElement ele) {
		return ElementSupport.describe(driverSupplier.get(), ele);
	}

	public void clearAndType(WebElement ele, String data) {
		if (ele == null || data == null) {
			reporter.reportStep("Cannot type - element or data is null", "fail", false);
			return;
		}

		try {
			long waitStartNanos = PerfClock.start();
			WebElement visibleElement = waitActions.waitForClickable(ele);
			long waitMs = PerfClock.elapsedMs(waitStartNanos);
			if (visibleElement == null) {
				reporter.reportStep("Element not visible for typing", "fail", true);
				return;
			}

			String shown = ElementSupport.reportable(visibleElement, data);   // read before typing: the page may change after
			long typeStartNanos = PerfClock.start();
			visibleElement.clear();
			visibleElement.sendKeys(data);
			long typeMs = PerfClock.elapsedMs(typeStartNanos);
			reporter.reportStep(String.format("Typed text: %s (wait: %dms, type: %dms, total: %dms)",
					shown, waitMs, typeMs, waitMs + typeMs), "info", false);

		} catch (TestStepFailedException e) {
			// The step already failed (e.g. "Element not visible for typing"): do not retype into it.
			throw e;
		} catch (ElementNotInteractableException e) {
			reporter.reportStep("Element not interactable: " + describe(ele), "fail", true);
		} catch (Exception e) {
			ElementSupport.pause(reporter, WaitUtils.getPollingIntervalMs());
			try {
				ele.clear();
				ele.sendKeys(data);
			} catch (Exception e1) {
				reporter.reportStep("Type failed: " + e1.getMessage() + " (first attempt: " + e + ")", "fail", true);
			}
		}
	}

	public void typeAndTab(WebElement ele, String data) {
		typeThenKey(ele, data, Keys.TAB, "Typed and tabbed", "Type and tab failed");
	}

	public void typeAndEnter(WebElement ele, String data) {
		typeThenKey(ele, data, Keys.ENTER, "Typed and entered", "Type and enter failed");
	}

	private void typeThenKey(WebElement ele, String data, Keys key, String doneMessage, String failMessage) {
		if (ele == null || data == null) {
			reporter.reportStep("Cannot type - element or data is null", "fail", false);
			return;
		}

		try {
			long waitStartNanos = PerfClock.start();
			WebElement visibleElement = ElementSupport.orFail(reporter, waitActions.waitForVisibility(ele),
					() -> "Element not visible for typing: " + describe(ele), true);
			long waitMs = PerfClock.elapsedMs(waitStartNanos);

			String shown = ElementSupport.reportable(visibleElement, data);   // read before typing: Enter or Tab may leave the page
			long typeStartNanos = PerfClock.start();
			visibleElement.clear();
			visibleElement.sendKeys(data, key);
			long typeMs = PerfClock.elapsedMs(typeStartNanos);
			reporter.reportStep(String.format("%s: %s (wait: %dms, type: %dms, total: %dms)",
					doneMessage, shown, waitMs, typeMs, waitMs + typeMs), "info", false);
		} catch (TestStepFailedException e) {
			throw e;
		} catch (Exception e) {
			reporter.reportStep(failMessage + ": " + e.getMessage(), "fail", true);
		}
	}

	public void append(WebElement ele, String data) {
		try {
			ele.sendKeys(data);
		} catch (WebDriverException e) {
			reporter.reportStep("Append failed: " + e.getMessage(), "fail", true);
		}
	}

	public void clear(WebElement ele) {
		try {
			ElementSupport.orFail(reporter, waitActions.waitForVisibility(ele),
					() -> "Element not visible for clear: " + describe(ele), true).clear();
		} catch (TestStepFailedException e) {
			throw e;
		} catch (ElementNotInteractableException e) {
			reporter.reportStep("Clear failed - element not interactable", "fail", true);
		} catch (Exception e) {
			reporter.reportStep("Clear failed: " + e.getMessage(), "fail", true);
		}
	}

	public void type(WebElement ele, String data) {
		try {
			ElementSupport.orFail(reporter, waitActions.waitForVisibility(ele),
					() -> "Element not visible for typing: " + describe(ele), true).sendKeys(data);
		} catch (TestStepFailedException e) {
			throw e;
		} catch (ElementNotInteractableException e) {
			reporter.reportStep("Element not interactable", "fail", true);
		} catch (Exception e) {
			reporter.reportStep("Type failed: " + e.getMessage(), "fail", true);
		}
	}
}
