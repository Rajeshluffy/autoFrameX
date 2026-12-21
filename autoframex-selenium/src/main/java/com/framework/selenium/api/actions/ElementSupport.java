package com.framework.selenium.api.actions;

import com.framework.exception.TestStepFailedException;
import com.framework.utils.StepReporter;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;

import com.framework.selenium.api.design.Locators;

/**
 * Stateless helpers shared by several action classes (locator translation,
 * element description for logging, interrupted-safe pausing) — kept in one
 * place instead of duplicated across {@link ClickActions}, {@link WaitActions},
 * {@link LocatorActions}, etc.
 */
final class ElementSupport {

	private static final String[] SENSITIVE_ATTRIBUTES = { "id", "name", "autocomplete" };
	private static final java.util.regex.Pattern SENSITIVE_FIELD =
			java.util.regex.Pattern.compile("(?i)passw|pwd|secret|token|cvv");

	private ElementSupport() {
	}

	/** Translates a {@link Locators} + value pair into a Selenium {@link By}, or {@code null} if unrecognized. */
	static By toBy(Locators locatorType, String value) {
		switch (locatorType) {
		case CLASS_NAME:
			return By.className(value);
		case CSS:
			return By.cssSelector(value);
		case ID:
			return By.id(value);
		case LINK_TEXT:
			return By.linkText(value);
		case NAME:
			return By.name(value);
		case PARTIAL_LINKTEXT:
			return By.partialLinkText(value);
		case TAGNAME:
			return By.tagName(value);
		case XPATH:
			return By.xpath(value);
		default:
			return null;
		}
	}

	/** Best-effort human-readable description of an element for log messages. */
	static String describe(WebElement ele) {
		try {
			String tag = ele.getTagName();
			String id = ele.getAttribute("id");
			String name = ele.getAttribute("name");

			if (id != null && !id.isEmpty()) {
				return tag + "[id='" + id + "']";
			} else if (name != null && !name.isEmpty()) {
				return tag + "[name='" + name + "']";
			} else {
				return tag;
			}
		} catch (Exception e) {
			return "unknown element";
		}
	}

	/**
	 * Gets element text without throwing; falls back to the {@code value} attribute, except for a field that holds a
	 * secret (clicking a filled password box used to write the password into the report).
	 */
	static String safeGetText(WebElement ele) {
		try {
			String text = ele.getText();
			if (text != null && !text.isEmpty()) {
				return text;
			}
			return isSensitive(ele) ? "" : ele.getAttribute("value");
		} catch (Exception e) {
			return "";
		}
	}

	/**
	 * {@code true} for a field that holds a secret: {@code type="password"}, or an id, name or autocomplete value that
	 * says so. When the element cannot be read, it is treated as sensitive: not showing what was typed costs a line in
	 * the report, showing it can cost a password.
	 */
	static boolean isSensitive(WebElement ele) {
		try {
			if ("password".equalsIgnoreCase(ele.getAttribute("type"))) {
				return true;
			}
			for (String attribute : SENSITIVE_ATTRIBUTES) {
				String value = ele.getAttribute(attribute);
				if (value != null && SENSITIVE_FIELD.matcher(value).find()) {
					return true;
				}
			}
			return false;
		} catch (Exception e) {
			return true;
		}
	}

	/** What the report may show of text typed into {@code ele}: the text itself, or {@code ***} for a secret field. */
	static String reportable(WebElement ele, String typed) {
		return isSensitive(ele) ? "***" : typed;
	}

	/**
	 * Returns {@code found}, or fails the step when a wait came back empty. The wait helpers return
	 * {@code null} on timeout (with only a warning), so an action that needs the element has to stop
	 * here; carrying on reports success for something that never happened.
	 */
	static <T> T orFail(StepReporter reporter, T found, String message, boolean snap) {
		if (found == null) {
			reporter.reportStep(message, "fail", snap);
			// reportStep("fail") throws; this covers a StepReporter that only records.
			throw new TestStepFailedException("Test failed: " + message);
		}
		return found;
	}

	/** Sleeps, reporting (not throwing) if interrupted. */
	static void pause(StepReporter reporter, int timeoutMs) {
		try {
			Thread.sleep(timeoutMs);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			if (reporter != null) {
				reporter.reportStep("Thread interrupted during pause", "warning", false);
			}
		}
	}
}
