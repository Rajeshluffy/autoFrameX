package com.framework.selenium.api.actions;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.DriverCommand;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.RemoteWebElement;
import org.openqa.selenium.remote.Response;
import org.openqa.selenium.remote.SessionId;
import org.testng.Assert;
import org.testng.annotations.Test;

import com.framework.utils.StepReporter;

/**
 * {@code chooseDate} built its script by pasting the value between quotes. A value with an apostrophe ended the string
 * early (a script error), and anything else in the value ran as JavaScript. The value is now an argument of the script.
 */
public class JsActionsEscapingTest {

	private static final class RecordingReporter implements StepReporter {
		final List<String> steps = new ArrayList<>();

		@Override
		public void reportStep(String desc, String status, boolean bSnap) {
			steps.add(status.toUpperCase() + ": " + desc);
		}

		@Override
		public void reportStep(String desc, String status) {
			reportStep(desc, status, true);
		}
	}

	private static final class Browser {
		final List<Map<String, ?>> scripts = new ArrayList<>();
		final RemoteWebDriver driver;

		Browser() {
			CommandExecutor executor = command -> {
				Response response = new Response(new SessionId("stub-session"));
				response.setState("success");
				if (DriverCommand.EXECUTE_SCRIPT.equals(command.getName())) {
					scripts.add(command.getParameters());
					response.setValue(null);
				} else {
					response.setValue(Map.of("browserName", "chrome"));
				}
				return response;
			};
			driver = new RemoteWebDriver(executor, new MutableCapabilities());
		}

		RemoteWebElement element() {
			RemoteWebElement element = new RemoteWebElement();
			element.setParent(driver);
			element.setId("element-1");
			return element;
		}
	}

	@Test
	public void theValueIsAnArgumentAndNeverPartOfTheScript() {
		Browser browser = new Browser();
		RecordingReporter reporter = new RecordingReporter();
		JsActions js = new JsActions(() -> browser.driver, reporter);
		String awkward = "O'Brien'); alert('x";

		js.chooseDate(browser.element(), awkward);

		Assert.assertEquals(browser.scripts.size(), 1, reporter.steps.toString());
		Map<String, ?> sent = browser.scripts.get(0);
		Assert.assertFalse(String.valueOf(sent.get("script")).contains("Brien"), "the value must not be pasted into the script");
		Assert.assertTrue(String.valueOf(sent.get("args")).contains(awkward), "it travels as an argument: " + sent.get("args"));
		Assert.assertTrue(reporter.steps.get(0).startsWith("PASS"), reporter.steps.toString());
	}

	@Test
	public void anOrdinaryDateStillWorks() {
		Browser browser = new Browser();
		JsActions js = new JsActions(() -> browser.driver, new RecordingReporter());

		js.chooseDate(browser.element(), "2026-12-24");

		Assert.assertTrue(String.valueOf(browser.scripts.get(0).get("args")).contains("2026-12-24"));
	}
}
